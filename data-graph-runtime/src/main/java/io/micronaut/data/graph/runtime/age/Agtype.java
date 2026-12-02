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
package io.micronaut.data.graph.runtime.age;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.graph.runtime.GraphEdge;
import io.micronaut.data.graph.runtime.GraphNode;
import io.micronaut.data.graph.runtime.GraphPathValue;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the text form of Apache AGE {@code agtype} values: JSON extended with type annotations such as
 * {@code ::vertex}, {@code ::edge}, {@code ::path} and {@code ::numeric}, which a JSON parser cannot read.
 * Parameters are plain JSON, written by Micronaut Serialization.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class Agtype {

    /**
     * How deeply objects and arrays may nest. Stored values are parsed recursively, so a value
     * nested deeper than any sensible graph property is refused rather than exhausting the stack.
     */
    private static final int MAX_DEPTH = 64;
    private static final String UNEXPECTED_END = "Unexpected end of input";

    private final String text;
    private int position;
    private int depth;
    private @Nullable String numberText;

    private Agtype(String text) {
        this.text = text;
    }

    /**
     * Parses an agtype value.
     *
     * @param text The text, or null for SQL NULL
     * @return The value: null, String, Boolean, Long, Double, BigDecimal, List, Map, GraphNode, GraphEdge or GraphPathValue
     */
    public static @Nullable Object parse(@Nullable String text) {
        if (text == null) {
            return null;
        }
        Agtype parser = new Agtype(text);
        Object value = parser.value();
        parser.skipWhitespace();
        if (parser.position != text.length()) {
            throw parser.error("Unexpected trailing input");
        }
        return value;
    }

    private @Nullable Object value() {
        // The text of a number is only that of this value, not of one before it
        numberText = null;
        skipWhitespace();
        if (position >= text.length()) {
            throw error(UNEXPECTED_END);
        }
        char c = text.charAt(position);
        Object value;
        if (c == '{') {
            value = object();
        } else if (c == '[') {
            value = array();
        } else if (c == '"') {
            value = string();
        } else if (text.startsWith("true", position)) {
            position += 4;
            value = Boolean.TRUE;
        } else if (text.startsWith("false", position)) {
            position += 5;
            value = Boolean.FALSE;
        } else if (text.startsWith("null", position)) {
            position += 4;
            value = null;
        } else {
            value = number();
        }
        skipWhitespace();
        if (text.startsWith("::", position)) {
            position += 2;
            int start = position;
            while (position < text.length() && Character.isLetter(text.charAt(position))) {
                position++;
            }
            value = annotate(value, text.substring(start, position));
        }
        return value;
    }

    private @Nullable Object annotate(@Nullable Object value, String type) {
        return switch (type) {
            case "vertex" -> {
                Map<?, ?> map = requireMap(value, type);
                yield new GraphNode(require(map, "id"), List.of(label(map)), properties(map));
            }
            case "edge" -> {
                Map<?, ?> map = requireMap(value, type);
                yield new GraphEdge(require(map, "id"), label(map), require(map, "start_id"), require(map, "end_id"), properties(map));
            }
            case "path" -> {
                if (!(value instanceof List<?> elements)) {
                    throw error("Expected a list for a path");
                }
                List<GraphNode> nodes = new ArrayList<>();
                List<GraphEdge> edges = new ArrayList<>();
                for (Object element : elements) {
                    if (element instanceof GraphNode node) {
                        nodes.add(node);
                    } else if (element instanceof GraphEdge edge) {
                        edges.add(edge);
                    }
                }
                yield new GraphPathValue(nodes, edges);
            }
            // NaN and the infinities are numeric values too, which a BigDecimal cannot hold
            case "numeric" -> value instanceof Number && numberText != null ? decimal(numberText) : value;
            case "float" -> value instanceof Number n ? n.doubleValue() : value;
            case "integer" -> value instanceof Number n ? n.longValue() : value;
            default -> value;
        };
    }

    private Map<?, ?> requireMap(@Nullable Object value, String type) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw error("Expected an object for a " + type);
    }

    private Object require(Map<?, ?> element, String key) {
        Object value = element.get(key);
        if (value == null) {
            throw error("Missing [" + key + "] in graph element");
        }
        return value;
    }

    private String label(Map<?, ?> element) {
        if (require(element, "label") instanceof String label) {
            return label;
        }
        throw error("The [label] of a graph element is not a string");
    }

    private static Map<String, Object> properties(Map<?, ?> element) {
        Object properties = element.get("properties");
        Map<String, Object> result = new LinkedHashMap<>();
        if (properties instanceof Map<?, ?> map) {
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
        }
        return result;
    }

    private Map<String, Object> object() {
        position++;
        enter();
        Map<String, Object> map = new LinkedHashMap<>();
        skipWhitespace();
        if (peek() == '}') {
            position++;
            depth--;
            return map;
        }
        while (true) {
            skipWhitespace();
            String key = string();
            skipWhitespace();
            expect(':');
            map.put(key, value());
            skipWhitespace();
            char c = next();
            if (c == '}') {
                depth--;
                return map;
            }
            if (c != ',') {
                throw error("Expected , or } in object");
            }
        }
    }

    private List<Object> array() {
        position++;
        enter();
        List<Object> list = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            position++;
            depth--;
            return list;
        }
        while (true) {
            list.add(value());
            skipWhitespace();
            char c = next();
            if (c == ']') {
                depth--;
                return list;
            }
            if (c != ',') {
                throw error("Expected , or ] in array");
            }
        }
    }

    private void enter() {
        if (++depth > MAX_DEPTH) {
            throw error("Value nests deeper than " + MAX_DEPTH + " levels");
        }
    }

    private String string() {
        expect('"');
        int start = position;
        while (position < text.length()) {
            char c = text.charAt(position++);
            if (c == '"') {
                return text.substring(start, position - 1);
            }
            if (c == '\\') {
                return escapedString(start);
            }
        }
        throw error(UNEXPECTED_END);
    }

    /**
     * Reads the rest of a string whose first escape sequence starts just before the position.
     *
     * @param start The position of the first character of the string
     * @return The string
     */
    private String escapedString(int start) {
        StringBuilder sb = new StringBuilder(Math.max(16, (position - start) * 2));
        sb.append(text, start, position - 1);
        escape(sb);
        while (true) {
            char nextChar = next();
            if (nextChar == '"') {
                return sb.toString();
            }
            if (nextChar == '\\') {
                escape(sb);
            } else {
                sb.append(nextChar);
            }
        }
    }

    private void escape(StringBuilder sb) {
        char escaped = next();
        switch (escaped) {
            case 'n' -> sb.append('\n');
            case 'r' -> sb.append('\r');
            case 't' -> sb.append('\t');
            case 'b' -> sb.append('\b');
            case 'f' -> sb.append('\f');
            case 'u' -> sb.append(unicodeEscape());
            default -> sb.append(escaped);
        }
    }

    private char unicodeEscape() {
        if (position + 4 > text.length()) {
            throw error("Unicode escape is cut short");
        }
        char c;
        try {
            c = (char) Integer.parseInt(text, position, position + 4, 16);
        } catch (NumberFormatException e) {
            throw error("Invalid unicode escape");
        }
        position += 4;
        return c;
    }

    private Object number() {
        int start = position;
        if (text.startsWith("-Infinity", position)) {
            position += 9;
            return Double.NEGATIVE_INFINITY;
        }
        if (text.startsWith("Infinity", position)) {
            position += 8;
            return Double.POSITIVE_INFINITY;
        }
        if (text.startsWith("NaN", position)) {
            position += 3;
            return Double.NaN;
        }
        boolean decimal = false;
        while (position < text.length()) {
            char c = text.charAt(position);
            if (Character.isDigit(c) || c == '-' || c == '+') {
                position++;
            } else if (c == '.' || c == 'e' || c == 'E') {
                decimal = true;
                position++;
            } else {
                break;
            }
        }
        String number = text.substring(start, position);
        if (number.isEmpty()) {
            throw error("Unexpected character");
        }
        // Kept for a following ::numeric annotation, which must not go through a double
        numberText = number;
        if (decimal) {
            try {
                return Double.valueOf(number);
            } catch (NumberFormatException e) {
                throw error("Malformed number");
            }
        }
        try {
            return Long.valueOf(number);
        } catch (NumberFormatException e) {
            // Larger than a long: agtype integers are 64-bit, so this is a numeric literal
            return decimal(number);
        }
    }

    /**
     * A number as a {@link BigDecimal}, which also checks its syntax: the error of a malformed number does not
     * carry the text, which may be personal data.
     */
    private BigDecimal decimal(String number) {
        try {
            return new BigDecimal(number);
        } catch (NumberFormatException e) {
            throw error("Malformed number");
        }
    }

    private void skipWhitespace() {
        while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
            position++;
        }
    }

    private char peek() {
        if (position >= text.length()) {
            throw error(UNEXPECTED_END);
        }
        return text.charAt(position);
    }

    private char next() {
        char c = peek();
        position++;
        return c;
    }

    private void expect(char expected) {
        if (next() != expected) {
            throw error("Expected '" + expected + "'");
        }
    }

    private IllegalArgumentException error(String message) {
        // The value is a database row, which may hold personal data, so only its length is reported
        return new IllegalArgumentException(message + " at position " + position + " of an agtype value of " + text.length() + " characters");
    }
}
