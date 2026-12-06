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
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.graph.model.GraphPath;
import io.micronaut.data.graph.model.query.builder.AgeStatements;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * Shared Apache AGE SQL constants, session/graph state helpers, and error mapping shared between the JDBC and
 * R2DBC drivers.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class AgeSupport {

    /**
     * State code indicating a session setting or graph is absent.
     */
    public static final int ABSENT = 0;

    /**
     * State code indicating a session setting or graph was created in the current transaction.
     */
    public static final int CURRENT_TRANSACTION = 1;

    /**
     * State code indicating a session setting or graph was committed by an earlier transaction.
     */
    public static final int COMMITTED = 2;

    /**
     * The branch of the state queries that reports a setting or graph committed by an earlier transaction.
     */
    public static final String ELSE_COMMITTED = " ELSE " + COMMITTED + " END";

    /**
     * PostgreSQL session setting recording that AGE has been loaded on the connection.
     */
    public static final String PREPARED_SETTING = "micronaut.age.prepared";

    /**
     * Prefix of the transaction-local setting recording that a graph was created in the current transaction.
     */
    public static final String CREATED_SETTING_PREFIX = "micronaut.age_created_";

    /**
     * Prefix of the session setting recording that indexes were created for a graph.
     */
    public static final String INDEXED_SETTING_PREFIX = "micronaut.age.indexed.g";

    /**
     * Statement adding {@code ag_catalog} to {@code search_path} when absent.
     */
    public static final String SEARCH_PATH = "SELECT set_config('search_path', concat_ws(', ', nullif(current_setting('search_path'), ''), 'ag_catalog'), false)"
        + " WHERE 'ag_catalog' <> ALL (current_schemas(false))";

    /**
     * SQL statement creating the AGE extension if absent.
     */
    public static final String CREATE_EXTENSION_SQL = "CREATE EXTENSION IF NOT EXISTS age";

    /**
     * SQL statement loading AGE into the PostgreSQL backend session.
     */
    public static final String LOAD_EXTENSION_SQL = "LOAD 'age'";

    /**
     * JDBC query inspecting a session preparation setting.
     */
    public static final String SESSION_STATE_JDBC_QUERY = "SELECT CASE WHEN coalesce(current_setting(?, true), '') = '' THEN " + ABSENT
        + " WHEN coalesce(current_setting(?, true), '') = transaction_timestamp()::text THEN " + CURRENT_TRANSACTION
        + ELSE_COMMITTED;

    /**
     * R2DBC query inspecting a session preparation setting.
     */
    public static final String SESSION_STATE_R2DBC_QUERY = "SELECT CASE WHEN coalesce(current_setting($1, true), '') = '' THEN " + ABSENT
        + " WHEN coalesce(current_setting($1, true), '') = transaction_timestamp()::text THEN " + CURRENT_TRANSACTION
        + ELSE_COMMITTED;

    /**
     * JDBC query inspecting graph creation state.
     */
    public static final String GRAPH_STATE_JDBC_QUERY = "SELECT CASE WHEN current_setting(?, true) = 'true'"
        + " OR xmin::text = (txid_current_if_assigned() % 4294967296)::text THEN " + CURRENT_TRANSACTION
        + ELSE_COMMITTED + " FROM ag_catalog.ag_graph WHERE name = ?";

    /**
     * R2DBC query inspecting graph creation state.
     */
    public static final String GRAPH_STATE_R2DBC_QUERY = "SELECT CASE WHEN current_setting($1, true) = 'true'"
        + " OR xmin::text = (txid_current_if_assigned() % 4294967296)::text THEN " + CURRENT_TRANSACTION
        + ELSE_COMMITTED + " FROM ag_catalog.ag_graph WHERE name = $2";

    /**
     * JDBC statement marking a session setting with the current transaction timestamp.
     */
    public static final String MARK_SESSION_JDBC_SQL = "SELECT set_config(?, transaction_timestamp()::text, false)";

    /**
     * R2DBC statement marking a session setting with the current transaction timestamp.
     */
    public static final String MARK_SESSION_R2DBC_SQL = "SELECT set_config($1, transaction_timestamp()::text, false)";

    /**
     * JDBC statement creating an AGE graph.
     */
    public static final String CREATE_GRAPH_JDBC_SQL = "SELECT ag_catalog.create_graph(?)";

    /**
     * R2DBC statement creating an AGE graph.
     */
    public static final String CREATE_GRAPH_R2DBC_SQL = "SELECT ag_catalog.create_graph($1)";

    /**
     * JDBC query checking whether an AGE graph exists.
     */
    public static final String GRAPH_EXISTS_JDBC_SQL = "SELECT 1 FROM ag_catalog.ag_graph WHERE name = ?";

    /**
     * R2DBC query checking whether an AGE graph exists.
     */
    public static final String GRAPH_EXISTS_R2DBC_SQL = "SELECT 1 FROM ag_catalog.ag_graph WHERE name = $1";

    /**
     * JDBC statement acquiring the transaction-scoped advisory lock for index creation.
     */
    public static final String ADVISORY_XACT_LOCK_JDBC_SQL = "SELECT pg_advisory_xact_lock(hashtext(?))";

    /**
     * R2DBC statement acquiring the transaction-scoped advisory lock for index creation.
     */
    public static final String ADVISORY_XACT_LOCK_R2DBC_SQL = "SELECT pg_advisory_xact_lock(hashtext($1))";

    /**
     * JDBC statement recording graph creation inside the current transaction.
     */
    public static final String MARK_CREATED_JDBC_SQL = "SELECT set_config(?, 'true', true)";

    /**
     * R2DBC statement recording graph creation inside the current transaction.
     */
    public static final String MARK_CREATED_R2DBC_SQL = "SELECT set_config($1, 'true', true)";

    private AgeSupport() {
    }

    /**
     * Computes the session setting key tracking index creation for a graph.
     *
     * @param graph The graph name
     * @return The session setting key
     */
    public static String indexedSetting(String graph) {
        return INDEXED_SETTING_PREFIX + HexFormat.of().formatHex(graph.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Computes the transaction-local setting key tracking creation of a graph.
     *
     * @param graph The graph name
     * @return The setting key
     */
    public static String createdSetting(String graph) {
        return CREATED_SETTING_PREFIX + graph;
    }

    /**
     * Builds the exception thrown when a tenant graph does not exist and automatic creation is disabled.
     *
     * @param graph The graph name
     * @return The exception
     */
    public static DataAccessException tenantGraphAbsent(String graph) {
        return new DataAccessException("Apache AGE graph [" + graph + "] of the current tenant does not exist. Create it, or set "
            + AgeConfiguration.PREFIX + ".create-tenant-graphs to true if tenant ids are trusted");
    }

    /**
     * Maps an AGE query error to {@link OptimisticLockException} on concurrent modification or
     * {@link DataAccessException} otherwise.
     *
     * @param message The contextual error message
     * @param cause   The underlying driver exception
     * @return The mapped exception
     */
    public static RuntimeException mapQueryError(String message, Throwable cause) {
        String causeMessage = cause.getMessage();
        boolean concurrentUpdate = causeMessage != null
            && (causeMessage.contains("Entity failed to be updated") || causeMessage.contains("Entity could not be locked for updating"));
        return concurrentUpdate ? new OptimisticLockException(message, cause) : new DataAccessException(message, cause);
    }

    /**
     * Rejects a query returning paths: the JSON form of an AGE path is the list of its vertices and edges, which
     * cannot be told apart from a list of graph elements, so paths are not read yet.
     *
     * @param preparedQuery The query
     * @throws UnsupportedOperationException if the query returns paths
     */
    public static void checkReadable(PreparedQuery<?, ?> preparedQuery) {
        if (GraphPath.class.isAssignableFrom(preparedQuery.getResultType())) {
            throw new UnsupportedOperationException("Path results are not supported on Apache AGE yet, see "
                + "https://github.com/micronaut-projects/micronaut-data/issues/4300: " + preparedQuery.getName());
        }
    }

    /**
     * Appends runtime sorting and pagination clauses inside the embedded Cypher block of an AGE SQL statement.
     *
     * @param query    The full AGE statement buffer
     * @param entity   The queried entity
     * @param sort     The runtime sort
     * @param limit    The runtime limit
     * @param appender Callback delegating to the base Cypher sort/limit appender
     */
    public static void appendCypherSortAndLimit(StringBuilder query,
                                                RuntimePersistentEntity<?> entity,
                                                Sort sort,
                                                Limit limit,
                                                SortAndLimitAppender appender) {
        String statement = query.toString();
        int start = AgeStatements.cypherStart(statement);
        int end = AgeStatements.cypherEnd(statement);
        if (start < 0 || end < start) {
            appender.append(query, entity, sort, limit);
            return;
        }
        StringBuilder cypher = new StringBuilder(statement.substring(start, end));
        appender.append(cypher, entity, sort, limit);
        query.replace(start, end, cypher.toString());
    }

    /**
     * Callback appending Cypher sort and limit clauses onto a buffer.
     */
    @FunctionalInterface
    public interface SortAndLimitAppender {

        /**
         * Appends sort and limit clauses onto {@code query}.
         *
         * @param query  The Cypher query buffer
         * @param entity The queried entity
         * @param sort   The sort order
         * @param limit  The pagination limit
         */
        void append(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort, Limit limit);
    }
}
