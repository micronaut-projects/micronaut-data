/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.graph.runtime;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal RFC 8259 JSON parser for schemaless graph property maps.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class GraphJson {

    private static final int MAX_DEPTH = 64;

    private final String text;
    private int position;
    private int depth;

    private GraphJson(String text) {
        this.text = text;
    }

    /**
     * Parses a JSON value into standard Java objects ({@link Map}, {@link List}, {@link String}, {@link Number},
     * {@link Boolean}, or {@code null}).
     *
     * @param text The JSON text
     * @return The parsed value
     */
    public static @Nullable Object parse(String text) {
        GraphJson parser = new GraphJson(text);
        parser.skipWhitespace();
        Object value = parser.readValue();
        parser.skipWhitespace();
        if (parser.position < parser.text.length()) {
            throw parser.error("Unexpected trailing character '" + parser.text.charAt(parser.position) + "'");
        }
        return value;
    }

    private @Nullable Object readValue() {
        skipWhitespace();
        if (position >= text.length()) {
            throw error("Unexpected end of JSON input");
        }
        char ch = text.charAt(position);
        return switch (ch) {
            case '{' -> readObject();
            case '[' -> readArray();
            case '"' -> readString();
            case 't' -> readLiteral("true", Boolean.TRUE);
            case 'f' -> readLiteral("false", Boolean.FALSE);
            case 'n' -> readLiteral("null", null);
            default -> {
                if (ch == '-' || (ch >= '0' && ch <= '9')) {
                    yield readNumber();
                }
                throw error("Unexpected character '" + ch + "'");
            }
        };
    }

    private Map<String, @Nullable Object> readObject() {
        enterNested();
        try {
            expect('{');
            Map<String, @Nullable Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                position++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) {
                    throw error("Expected JSON object key string");
                }
                String key = readString();
                skipWhitespace();
                expect(':');
                Object value = readValue();
                map.put(key, value);
                skipWhitespace();
                if (peek(',')) {
                    position++;
                } else if (peek('}')) {
                    position++;
                    return map;
                } else {
                    throw error("Expected ',' or '}' in JSON object");
                }
            }
        } finally {
            depth--;
        }
    }

    private List<@Nullable Object> readArray() {
        enterNested();
        try {
            expect('[');
            List<@Nullable Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                position++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                if (peek(',')) {
                    position++;
                } else if (peek(']')) {
                    position++;
                    return list;
                } else {
                    throw error("Expected ',' or ']' in JSON array");
                }
            }
        } finally {
            depth--;
        }
    }

    private String readString() {
        expect('"');
        int start = position;
        int len = text.length();
        while (position < len) {
            char ch = text.charAt(position);
            if (ch == '"') {
                String value = text.substring(start, position);
                position++;
                return value;
            }
            if (ch == '\\') {
                return readEscapedString(start);
            }
            if (ch < 0x20) {
                throw error("Unescaped control character in JSON string");
            }
            position++;
        }
        throw error("Unterminated JSON string");
    }

    private String readEscapedString(int start) {
        StringBuilder out = new StringBuilder();
        out.append(text, start, position);
        int len = text.length();
        while (position < len) {
            char ch = text.charAt(position++);
            if (ch == '"') {
                return out.toString();
            }
            if (ch == '\\') {
                if (position >= len) {
                    throw error("Unterminated escape sequence in JSON string");
                }
                char esc = text.charAt(position++);
                switch (esc) {
                    case '"', '\\', '/' -> out.append(esc);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> out.append(readUnicodeEscape());
                    default -> throw error("Invalid escape sequence '\\" + esc + "'");
                }
            } else if (ch < 0x20) {
                throw error("Unescaped control character in JSON string");
            } else {
                out.append(ch);
            }
        }
        throw error("Unterminated JSON string");
    }

    private char readUnicodeEscape() {
        if (position + 4 > text.length()) {
            throw error("Incomplete \\uXXXX unicode escape");
        }
        try {
            char decoded = (char) Integer.parseInt(text, position, position + 4, 16);
            position += 4;
            return decoded;
        } catch (NumberFormatException e) {
            throw error("Invalid unicode escape '\\u" + text.substring(position, position + 4) + "'");
        }
    }

    private Number readNumber() {
        int start = position;
        readIntegerPart();
        boolean fraction = readFraction();
        boolean exponent = readExponent();
        return toNumber(text.substring(start, position), fraction || exponent);
    }

    private void readIntegerPart() {
        if (text.charAt(position) == '-') {
            position++;
        }
        if (position >= text.length()) {
            throw error("Invalid JSON number");
        }
        if (text.charAt(position) == '0') {
            position++;
        } else if (isDigit(position)) {
            consumeDigits();
        } else {
            throw error("Invalid JSON number");
        }
    }

    private boolean readFraction() {
        if (position >= text.length() || text.charAt(position) != '.') {
            return false;
        }
        position++;
        if (!isDigit(position)) {
            throw error("Expected digit after decimal point");
        }
        consumeDigits();
        return true;
    }

    private boolean readExponent() {
        if (position >= text.length() || (text.charAt(position) != 'e' && text.charAt(position) != 'E')) {
            return false;
        }
        position++;
        if (position < text.length() && (text.charAt(position) == '+' || text.charAt(position) == '-')) {
            position++;
        }
        if (!isDigit(position)) {
            throw error("Expected digit in exponent");
        }
        consumeDigits();
        return true;
    }

    private boolean isDigit(int index) {
        return index < text.length() && text.charAt(index) >= '0' && text.charAt(index) <= '9';
    }

    private Number toNumber(String raw, boolean floating) {
        if (floating) {
            try {
                return Double.valueOf(raw);
            } catch (NumberFormatException e) {
                throw error("Invalid JSON number: " + raw);
            }
        }
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            try {
                return new BigInteger(raw);
            } catch (NumberFormatException ex) {
                throw error("Invalid JSON integer: " + raw);
            }
        }
    }

    private void consumeDigits() {
        int len = text.length();
        while (position < len) {
            char ch = text.charAt(position);
            if (ch >= '0' && ch <= '9') {
                position++;
            } else {
                break;
            }
        }
    }

    private @Nullable Object readLiteral(String literal, @Nullable Object value) {
        if (!text.startsWith(literal, position)) {
            throw error("Expected '" + literal + "'");
        }
        position += literal.length();
        return value;
    }

    private void enterNested() {
        if (++depth > MAX_DEPTH) {
            throw error("JSON nesting exceeds maximum depth of " + MAX_DEPTH);
        }
    }

    private void skipWhitespace() {
        int len = text.length();
        while (position < len) {
            char ch = text.charAt(position);
            if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                position++;
            } else {
                break;
            }
        }
    }

    private boolean peek(char expected) {
        return position < text.length() && text.charAt(position) == expected;
    }

    private void expect(char expected) {
        if (!peek(expected)) {
            throw error("Expected '" + expected + "'");
        }
        position++;
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " at position " + position);
    }
}
