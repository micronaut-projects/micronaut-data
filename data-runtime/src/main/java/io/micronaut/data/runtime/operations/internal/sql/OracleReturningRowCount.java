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
package io.micronaut.data.runtime.operations.internal.sql;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.runtime.StoredQuery;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * Adds the number of changed rows to the PL/SQL block of an Oracle {@code UPDATE} or {@code DELETE} with a
 * {@code RETURNING} clause. The block sets its OUT parameters to {@code null} when no row matched, which can also be the
 * values of a row.
 *
 * @since 5.3.0
 */
@Internal
public final class OracleReturningRowCount {

    private static final String BEGIN = "begin";
    private static final String END = "end;";

    private OracleReturningRowCount() {
    }

    /**
     * Finds the SQL to execute.
     *
     * @param storedQuery The query
     * @return The SQL, which returns the number of changed rows if {@link #isCounted}
     */
    public static String getQuery(SqlStoredQuery<?, ?> storedQuery) {
        String query = isReturningChange(storedQuery) ? addTo(storedQuery.getQuery()) : null;
        return query != null ? query : storedQuery.getQuery();
    }

    /**
     * Whether the SQL of {@link #getQuery} has an OUT parameter with the number of changed rows after the returned
     * columns.
     *
     * @param storedQuery The query
     * @return true if the changed rows are counted
     */
    public static boolean isCounted(SqlStoredQuery<?, ?> storedQuery) {
        return isReturningChange(storedQuery) && addTo(storedQuery.getQuery()) != null;
    }

    private static boolean isReturningChange(SqlStoredQuery<?, ?> storedQuery) {
        StoredQuery.OperationType operationType = storedQuery.getOperationType();
        return storedQuery.getDialect() == Dialect.ORACLE
            && (operationType == StoredQuery.OperationType.UPDATE_RETURNING || operationType == StoredQuery.OperationType.DELETE_RETURNING);
    }

    /**
     * Adds an OUT parameter with the number of changed rows after the existing parameters.
     *
     * @param query The PL/SQL block
     * @return The block with the parameter, or {@code null} if the block has more than the one statement, so that the
     * rows of that statement cannot be counted
     */
    static @Nullable String addTo(String query) {
        String block = query.strip();
        String lowerCase = block.toLowerCase(Locale.ENGLISH);
        if (!lowerCase.startsWith(BEGIN) || !lowerCase.endsWith(END)) {
            return null;
        }
        int end = endOfSingleStatement(block.substring(0, block.length() - END.length()));
        // not at the end of the block, where a line comment could hide it
        return end < 0 ? null : block.substring(0, end) + " ? := SQL%ROWCOUNT;" + block.substring(end);
    }

    /**
     * @return The index after the first semicolon outside literals, quoted names and comments, or -1 if there is none
     * or if more than comments follow it
     */
    private static int endOfSingleStatement(String statement) {
        int end = -1;
        int i = 0;
        while (i < statement.length()) {
            char c = statement.charAt(i);
            if (end >= 0 && !Character.isWhitespace(c) && !isComment(statement, i)) {
                return -1;
            }
            if (c == ';') {
                end = i + 1;
            }
            i = skip(statement, i, c);
        }
        return end;
    }

    private static boolean isComment(String statement, int index) {
        return statement.startsWith("--", index) || statement.startsWith("/*", index);
    }

    /**
     * @return The index after the literal, the quoted name, the comment or the character at the index
     */
    private static int skip(String statement, int index, char c) {
        if (c == '\'') {
            if (isAlternativeQuote(statement, index)) {
                int delimiter = statement.codePointAt(index + 1);
                int end = switch (delimiter) {
                    case '[' -> ']';
                    case '(' -> ')';
                    case '{' -> '}';
                    case '<' -> '>';
                    default -> delimiter;
                };
                return after(statement, Character.toString(end) + "'", index + 1 + Character.charCount(delimiter));
            }
            // a doubled quote is read as the start of the next literal
            return after(statement, "'", index + 1);
        }
        if (c == '"') {
            return after(statement, "\"", index + 1);
        }
        if (statement.startsWith("--", index)) {
            return after(statement, "\n", index + 2);
        }
        if (statement.startsWith("/*", index)) {
            return after(statement, "*/", index + 2);
        }
        return index + 1;
    }

    /**
     * Whether the quote at the index starts a literal such as {@code q'[it's]'} or {@code nq'[it's]'}.
     */
    private static boolean isAlternativeQuote(String statement, int index) {
        int start = index - 1;
        if (start < 0 || Character.toLowerCase(statement.charAt(start)) != 'q' || index + 1 == statement.length()) {
            return false;
        }
        if (start > 0 && Character.toLowerCase(statement.charAt(start - 1)) == 'n') {
            start--;
        }
        return start == 0 || !Character.isJavaIdentifierPart(statement.charAt(start - 1));
    }

    private static int after(String statement, String end, int from) {
        int index = statement.indexOf(end, from);
        return index < 0 ? statement.length() : index + end.length();
    }
}
