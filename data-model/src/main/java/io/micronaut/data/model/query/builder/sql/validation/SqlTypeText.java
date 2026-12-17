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
package io.micronaut.data.model.query.builder.sql.validation;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;

/**
 * Reads the parts of a column type text, like {@code "pg_catalog" . varchar(255)} or {@code NUMERIC(10, -2)}, in a
 * single pass over the text, without backtracking.
 * <p>
 * An identifier is a quoted one, with its escaped delimiters ({@code "a""b"}, {@code `a``b`}, {@code [a]]b]}), or a plain
 * one, starting with a letter or an underscore followed by letters, numbers, underscores and dollars. The whitespace is
 * the one of the regular expressions: space, tab, line feed, vertical tab, form feed and carriage return.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class SqlTypeText {

    // The arguments fit an int
    private static final int MAX_DIGITS = 9;
    private static final int LENGTH_SEMANTICS_LENGTH = 4;

    private SqlTypeText() {
        // Static methods only
    }

    /**
     * Removes the leading whitespace and the schema qualifiers, like {@code pg_catalog.} or {@code "pg_catalog" . } in
     * {@code "pg_catalog" . "varchar"}.
     *
     * @param text The type text
     * @return The text after the qualifiers
     */
    static String stripLeadingQualifiers(String text) {
        int start = skipWhitespace(text, 0);
        int next = qualifierEnd(text, start);
        while (next >= 0) {
            start = next;
            next = qualifierEnd(text, start);
        }
        return text.substring(start);
    }

    /**
     * Reads the type name at the start of the text, made of identifiers separated by whitespace, like
     * {@code CHARACTER VARYING}, followed by its first arguments, like {@code (255)}, {@code (255 CHAR)} or {@code (10, -2)}.
     *
     * @param text The type text without its qualifiers
     * @return The type name and its arguments, or null if the type name isn't followed by arguments
     */
    static @Nullable TypeArguments leadingTypeArguments(String text) {
        int nameStart = skipWhitespace(text, 0);
        int nameEnd = identifierEnd(text, nameStart);
        if (nameEnd < 0) {
            return null;
        }
        int next = followingIdentifierEnd(text, nameEnd);
        while (next >= 0) {
            nameEnd = next;
            next = followingIdentifierEnd(text, nameEnd);
        }
        return arguments(text, nameEnd, text.substring(nameStart, nameEnd), true);
    }

    /**
     * Finds the first arguments list of the text, like {@code (255)} or {@code (10, -2)}.
     *
     * @param text The type text without its qualifiers
     * @return The arguments, with an empty type name, or null if there are none
     */
    static @Nullable TypeArguments firstTypeArguments(String text) {
        int open = text.indexOf('(');
        TypeArguments arguments = null;
        while (open >= 0 && arguments == null) {
            arguments = arguments(text, open, "", false);
            open = text.indexOf('(', open + 1);
        }
        return arguments;
    }

    /**
     * @param token A type name token, like {@code integer[3][3]}
     * @return The start of the array suffix of the token, made of {@code []} or {@code [3]} dimensions, the length of the
     * token if there is none
     */
    static int arraySuffixStart(String token) {
        int start = token.length();
        int next = arrayDimensionStart(token, start);
        while (next >= 0) {
            start = next;
            next = arrayDimensionStart(token, start);
        }
        return start;
    }

    /**
     * @return The start of the array dimension, like {@code [3]}, ending at the index, or -1
     */
    private static int arrayDimensionStart(String token, int end) {
        if (end == 0 || token.charAt(end - 1) != ']') {
            return -1;
        }
        int i = end - 2;
        while (i >= 0 && isDigit(token.charAt(i))) {
            i--;
        }
        return i >= 0 && token.charAt(i) == '[' ? i : -1;
    }

    /**
     * @return The end of the qualifier at the index, after its dot and the following whitespace, or -1
     */
    private static int qualifierEnd(String text, int start) {
        int end = identifierEnd(text, start);
        if (end < 0) {
            return -1;
        }
        int dot = skipWhitespace(text, end);
        return dot < text.length() && text.charAt(dot) == '.' ? skipWhitespace(text, dot + 1) : -1;
    }

    /**
     * @return The end of the identifier following the whitespace at the index, or -1
     */
    private static int followingIdentifierEnd(String text, int start) {
        int next = skipWhitespace(text, start);
        return next == start ? -1 : identifierEnd(text, next);
    }

    /**
     * @return The end of the identifier at the index, or -1
     */
    private static int identifierEnd(String text, int start) {
        if (start >= text.length()) {
            return -1;
        }
        char c = text.charAt(start);
        return switch (c) {
            case '"', '`' -> quotedIdentifierEnd(text, start, c);
            case '[' -> quotedIdentifierEnd(text, start, ']');
            default -> plainIdentifierEnd(text, start);
        };
    }

    /**
     * @return The end of the quoted identifier at the index, not empty, with its escaped (doubled) closing delimiters, or -1
     */
    private static int quotedIdentifierEnd(String text, int start, char closing) {
        int i = start + 1;
        while (i < text.length()) {
            if (text.charAt(i) != closing) {
                i++;
            } else if (i + 1 < text.length() && text.charAt(i + 1) == closing) {
                i += 2;
            } else {
                return i > start + 1 ? i + 1 : -1;
            }
        }
        return -1;
    }

    private static int plainIdentifierEnd(String text, int start) {
        int first = text.codePointAt(start);
        if (!Character.isLetter(first) && first != '_') {
            return -1;
        }
        int i = start + Character.charCount(first);
        while (i < text.length() && isIdentifierPart(text.codePointAt(i))) {
            i += Character.charCount(text.codePointAt(i));
        }
        return i;
    }

    private static boolean isIdentifierPart(int codePoint) {
        if (Character.isLetter(codePoint) || codePoint == '_' || codePoint == '$') {
            return true;
        }
        int type = Character.getType(codePoint);
        return type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
    }

    /**
     * Reads the arguments list at the index: an opening parenthesis, a size of 1 to 9 digits, a length semantics if
     * allowed ({@code CHAR} or {@code BYTE}), an optional signed scale of 1 to 9 digits and a closing parenthesis.
     */
    private static @Nullable TypeArguments arguments(String text, int start, String typeName, boolean lengthSemantics) {
        int open = skipWhitespace(text, start);
        if (open >= text.length() || text.charAt(open) != '(') {
            return null;
        }
        int sizeStart = skipWhitespace(text, open + 1);
        int sizeEnd = digitsEnd(text, sizeStart);
        if (sizeEnd < 0) {
            return null;
        }
        int i = skipWhitespace(text, sizeEnd);
        if (lengthSemantics) {
            i = skipLengthSemantics(text, i);
        }
        String scale = null;
        if (i < text.length() && text.charAt(i) == ',') {
            int scaleStart = skipWhitespace(text, i + 1);
            int scaleEnd = signedDigitsEnd(text, scaleStart);
            if (scaleEnd < 0) {
                return null;
            }
            scale = text.substring(scaleStart, scaleEnd);
            i = skipWhitespace(text, scaleEnd);
        }
        if (i >= text.length() || text.charAt(i) != ')') {
            return null;
        }
        return new TypeArguments(typeName, Integer.parseInt(text.substring(sizeStart, sizeEnd)), scale);
    }

    private static int skipLengthSemantics(String text, int start) {
        boolean semantics = text.regionMatches(true, start, "CHAR", 0, LENGTH_SEMANTICS_LENGTH)
            || text.regionMatches(true, start, "BYTE", 0, LENGTH_SEMANTICS_LENGTH);
        return semantics ? skipWhitespace(text, start + LENGTH_SEMANTICS_LENGTH) : start;
    }

    private static int signedDigitsEnd(String text, int start) {
        boolean sign = start < text.length() && (text.charAt(start) == '+' || text.charAt(start) == '-');
        return digitsEnd(text, sign ? start + 1 : start);
    }

    /**
     * @return The end of the 1 to 9 digits at the index, or -1
     */
    private static int digitsEnd(String text, int start) {
        int i = start;
        while (i < text.length() && isDigit(text.charAt(i))) {
            i++;
        }
        int count = i - start;
        return count >= 1 && count <= MAX_DIGITS ? i : -1;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int skipWhitespace(String text, int start) {
        int i = start;
        while (i < text.length() && isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    /**
     * The first arguments of a type.
     *
     * @param typeName The type name, as written, empty if not read
     * @param size The length or the precision
     * @param scale The scale, as written with its sign, or null
     */
    record TypeArguments(String typeName, int size, @Nullable String scale) {
    }
}
