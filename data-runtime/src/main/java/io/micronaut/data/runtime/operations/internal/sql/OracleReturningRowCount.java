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
        String statement = block.substring(0, block.length() - END.length()).stripTrailing();
        return isSingleStatement(statement) ? statement + " ? := SQL%ROWCOUNT; END;" : null;
    }

    /**
     * Whether the first semicolon outside quotes ends the text. A comment can have an unpaired quote, so that any
     * semicolon counts when there is one. This errs on the side of not counting the rows.
     */
    private static boolean isSingleStatement(String statement) {
        boolean comments = statement.contains("--") || statement.contains("/*");
        char quote = 0;
        for (int i = 0; i < statement.length(); i++) {
            char c = statement.charAt(i);
            if (c == ';' && (quote == 0 || comments)) {
                return quote == 0 && i == statement.length() - 1;
            }
            if (quote != 0) {
                // a doubled quote ends and starts the literal again
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            }
        }
        return false;
    }
}
