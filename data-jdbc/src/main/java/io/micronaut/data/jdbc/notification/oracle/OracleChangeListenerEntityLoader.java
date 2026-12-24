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
package io.micronaut.data.jdbc.notification.oracle;

import io.micronaut.core.util.StringUtils;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.jdbc.mapper.SqlResultConsumer;
import io.micronaut.data.jdbc.operations.JdbcRepositoryOperations;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.runtime.operations.internal.query.BindableParametersStoredQuery;
import io.micronaut.data.runtime.operations.internal.sql.DefaultSqlPreparedQuery;
import io.micronaut.data.runtime.operations.internal.sql.DefaultSqlStoredQuery;
import io.micronaut.data.runtime.query.internal.BasicStoredQuery;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Loads the current entity state using the {@code ROWID} from an Oracle notification.
 *
 * <p>The query reads the row that matches the {@code ROWID} when the reload runs, or returns
 * {@code null} if no row matches. See {@link OracleChangeEventMetadata} for the limitations of
 * using a {@code ROWID} to identify a changed entity.</p>
 *
 * <p>The loader shares one immutable stored-query template across reloads. Each reload creates
 * a prepared query with its own {@code ROWID} value, allowing concurrent reloads without sharing
 * parameter values.</p>
 *
 * <p>A notification can report many rows. {@link #newBatch(Collection)} derives a
 * {@code ROWID IN (...)} query from the same template, chunked to Oracle's limit of
 * {@value #MAX_BATCH_SIZE} expressions per list, so the rows of one notification are loaded in one
 * round-trip per chunk instead of one per row. Batching is disabled when the template does not have the
 * expected generated shape.</p>
 *
 * @param <E> The entity type.
 */
final class OracleChangeListenerEntityLoader<E> {
    /**
     * Oracle limits an expression list, such as the {@code IN} list, to 1000 expressions (ORA-01795).
     */
    static final int MAX_BATCH_SIZE = 1000;
    private static final Logger LOG = LoggerFactory.getLogger(OracleChangeListenerEntityLoader.class);
    private static final QueryParameterBinding ROW_ID_BINDING = new RowIdQueryParameterBinding();
    private static final String ROW_ID_COLUMN = "MN_DCN_ROWID_";
    private static final String SELECT = "SELECT ";
    private static final String ROW_ID_PREDICATE = "ROWID = ?";

    private final JdbcRepositoryOperations operations;
    private final Class<E> entityType;
    private final RuntimePersistentEntity<E> persistentEntity;
    private final DefaultSqlStoredQuery<E, E> sqlStoredQuery;
    private final @Nullable OracleReloadConnection reloadConnection;
    private final @Nullable String batchQueryHead;
    private final @Nullable String batchQueryTail;

    /**
     * Creates an immutable stored-query template for loading the entity by ROWID.
     *
     * @param operations the datasource operations used to load the entity
     * @param entityType the persistent entity class
     * @param query      the generated ROWID reload query
     */
    OracleChangeListenerEntityLoader(JdbcRepositoryOperations operations, Class<?> entityType, String query) {
        this(operations, null, entityType, query);
    }

    /**
     * Creates an immutable stored-query template for loading the entity by ROWID.
     *
     * @param operations       the datasource operations used to load the entity
     * @param reloadConnection the connection handling for batched reloads, or {@code null} to disable batching
     * @param entityType       the persistent entity class
     * @param query            the generated ROWID reload query
     */
    @SuppressWarnings("unchecked")
    OracleChangeListenerEntityLoader(JdbcRepositoryOperations operations,
                                     @Nullable OracleReloadConnection reloadConnection,
                                     Class<?> entityType,
                                     String query) {
        this.operations = operations;
        this.reloadConnection = reloadConnection;
        Class<E> resolvedEntityType = (Class<E>) entityType;
        this.entityType = resolvedEntityType;
        RuntimePersistentEntity<E> entity = operations.getEntity(resolvedEntityType);
        this.persistentEntity = entity;
        StoredQuery<E, E> storedQuery = new BasicStoredQuery<>(query, StringUtils.EMPTY_STRING_ARRAY,
            List.of(ROW_ID_BINDING), resolvedEntityType, resolvedEntityType, StoredQuery.OperationType.QUERY);
        SqlQueryBuilder queryBuilder = new SqlQueryBuilder(Dialect.ORACLE);
        this.sqlStoredQuery = new DefaultSqlStoredQuery<>(storedQuery, entity, queryBuilder,
            operations.getConversionService());
        String[] batchQueryParts = batchQueryParts(query);
        this.batchQueryHead = batchQueryParts == null ? null : batchQueryParts[0];
        this.batchQueryTail = batchQueryParts == null ? null : batchQueryParts[1];
    }

    /**
     * Splits the single-row template around its {@code ROWID} predicate so a batch query can select
     * the {@code ROWID} with the mapped columns and filter by a list of values.
     *
     * <p>The generated template selects the entity's columns from its single mapped table and filters
     * only by {@code ROWID = ?}. Any other shape, including {@code SELECT *} or {@code DISTINCT},
     * disables batching rather than risk an invalid or semantically different query. Batching is
     * also disabled when the template already contains the synthetic ROWID column label.</p>
     *
     * @param query the single-row reload query
     * @return the text before and after the {@code IN} list values, or {@code null} if batching is unsupported
     */
    static String @Nullable [] batchQueryParts(String query) {
        String trimmed = query.strip();
        if (!trimmed.regionMatches(true, 0, SELECT, 0, SELECT.length())) {
            return null;
        }
        String selectList = trimmed.substring(SELECT.length()).stripLeading();
        String upperSelectList = selectList.toUpperCase(Locale.ROOT);
        if (selectList.startsWith("*") || upperSelectList.startsWith("DISTINCT") || upperSelectList.startsWith("ALL ")
            || upperSelectList.contains(ROW_ID_COLUMN)) {
            // A mapped column with the synthetic label would be read from the wrong column by name.
            return null;
        }
        int predicate = selectList.indexOf(ROW_ID_PREDICATE);
        if (predicate < 0
            || predicate != selectList.lastIndexOf(ROW_ID_PREDICATE)
            || selectList.indexOf('?') != selectList.lastIndexOf('?')) {
            return null;
        }
        String head = SELECT + "ROWIDTOCHAR(ROWID) AS " + ROW_ID_COLUMN + ","
            + selectList.substring(0, predicate) + "ROWID IN (";
        String tail = ")" + selectList.substring(predicate + ROW_ID_PREDICATE.length());
        return new String[] {head, tail};
    }

    /**
     * Loads the current entity state for a notification's ROWID.
     *
     * @param rowId the affected Oracle ROWID
     * @return the current mapped entity, or {@code null} if no row is found
     */
    @Nullable E reload(String rowId) {
        return operations.findOne(new RowIdPreparedQuery(rowId));
    }

    /**
     * Creates a lazily loaded batch for the rows of one notification.
     *
     * @param rowIds the distinct ROWIDs that require reloading
     * @return the batch, or {@code null} when batching does not apply and rows are reloaded individually
     */
    @Nullable Batch newBatch(Collection<String> rowIds) {
        if (rowIds.size() < 2 || batchQueryHead == null || reloadConnection == null) {
            return null;
        }
        return new Batch(List.copyOf(rowIds));
    }

    /**
     * Loads the current state of the given rows with {@code ROWID IN (...)} queries.
     *
     * <p>Each chunk opens a connection scope with the same definition as a repository read,
     * including the configured read-only flag, joins it through the repository operations, which
     * apply the tenant schema as for a single-row read, then streams the rows through the repository
     * operations, so entities are mapped exactly as by {@code findOne}, including {@code @PostLoad}
     * callbacks. A result consumer reads the synthetic first column to associate each mapped entity
     * with its ROWID and records it in {@code entities} immediately, so rows loaded before a failure
     * remain available.</p>
     *
     * @param rowIds   the distinct ROWIDs to load
     * @param entities receives the loaded entities by ROWID; rows that no longer exist are absent
     */
    void reloadAll(List<String> rowIds, Map<String, E> entities) {
        OracleReloadConnection connection = Objects.requireNonNull(reloadConnection, "reloadConnection");
        ConnectionOperations<Connection> connectionOperations = connection.connectionOperations();
        if (!connection.allowConnectionPerOperation() && connectionOperations.findConnectionStatus().isEmpty()) {
            throw new DataAccessException("Connection is required for a batched ROWID reload");
        }
        for (int from = 0; from < rowIds.size(); from += MAX_BATCH_SIZE) {
            List<String> chunk = rowIds.subList(from, Math.min(rowIds.size(), from + MAX_BATCH_SIZE));
            RowIdBatchPreparedQuery query = new RowIdBatchPreparedQuery(chunk, entities);
            // The outer scope opens the connection like a repository read, including its read-only flag;
            // the joined operations scope applies the tenant schema like findOne before streaming the rows.
            connectionOperations.execute(connection.definition(), status -> operations.execute(joined -> {
                try (Stream<E> stream = operations.findStream(query)) {
                    stream.forEach(ignored -> {
                        // The result consumer records each entity with its ROWID.
                    });
                }
                return Boolean.TRUE;
            }));
        }
    }

    /**
     * Builds the batch query for the given number of ROWIDs.
     *
     * @param size the number of ROWIDs, at most {@link #MAX_BATCH_SIZE}
     * @return the SQL query
     */
    String batchQuery(int size) {
        String head = Objects.requireNonNull(batchQueryHead, "batchQueryHead");
        String tail = Objects.requireNonNull(batchQueryTail, "batchQueryTail");
        StringBuilder sql = new StringBuilder(head.length() + tail.length() + size * 2);
        sql.append(head);
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                sql.append(',');
            }
            sql.append('?');
        }
        return sql.append(tail).toString();
    }

    /**
     * Creates the stored query for a batch of the given size.
     *
     * @param size the number of ROWIDs
     * @return the stored query
     */
    private DefaultSqlStoredQuery<E, E> batchStoredQuery(int size) {
        StoredQuery<E, E> storedQuery = new BasicStoredQuery<>(batchQuery(size), StringUtils.EMPTY_STRING_ARRAY,
            Collections.nCopies(size, ROW_ID_BINDING), entityType, entityType, StoredQuery.OperationType.QUERY);
        return new DefaultSqlStoredQuery<>(storedQuery, persistentEntity,
            new SqlQueryBuilder(Dialect.ORACLE), operations.getConversionService());
    }

    /**
     * The reload state shared by the events of one notification.
     *
     * <p>The first entity request loads every row of the notification, so the entity load still runs
     * inside listener advice and failures reach the listener's exception handling. Each loaded entity
     * is handed out once. A row missing from the batch result, a repeated request for the same row, or
     * a row not yet loaded when a batch query failed falls back to the single-row reload, matching the
     * behavior without batching. The batch is attempted once.</p>
     */
    final class Batch {
        private final List<String> rowIds;
        private final Map<String, E> loaded;
        private boolean attempted;

        private Batch(List<String> rowIds) {
            this.rowIds = rowIds;
            this.loaded = HashMap.newHashMap(rowIds.size());
        }

        /**
         * Returns the batch-loaded state of a row, loading the batch on first use.
         *
         * @param rowId the affected Oracle ROWID
         * @return the current mapped entity, or {@code null} if no row is found
         */
        synchronized @Nullable E reload(String rowId) {
            if (!attempted) {
                attempted = true;
                try {
                    reloadAll(rowIds, loaded);
                } catch (RuntimeException e) {
                    // Rows mapped before the failure stay available; only the others are reloaded individually.
                    LOG.debug("Batch ROWID reload of [{}] rows failed after loading [{}]; reloading the remaining rows individually",
                        rowIds.size(), loaded.size(), e);
                }
            }
            E entity = loaded.remove(rowId);
            if (entity != null) {
                return entity;
            }
            return OracleChangeListenerEntityLoader.this.reload(rowId);
        }
    }

    /**
     * Supplies the notification-specific ROWID to an otherwise immutable SQL query template.
     */
    private final class RowIdPreparedQuery extends DefaultSqlPreparedQuery<E, E> {
        private final String rowId;

        RowIdPreparedQuery(String rowId) {
            super(OracleChangeListenerEntityLoader.this.sqlStoredQuery);
            this.rowId = rowId;
        }

        @Override
        public void bindParameters(BindableParametersStoredQuery.Binder binder) {
            binder.bindOne(ROW_ID_BINDING, rowId);
        }
    }

    /**
     * Binds one chunk of ROWIDs to a batch query and records each mapped entity by ROWID.
     */
    private final class RowIdBatchPreparedQuery extends DefaultSqlPreparedQuery<E, E> {
        private final List<String> rowIds;
        private final SqlResultConsumer<E> resultConsumer;

        RowIdBatchPreparedQuery(List<String> rowIds, Map<String, E> entities) {
            super(batchStoredQuery(rowIds.size()));
            this.rowIds = rowIds;
            this.resultConsumer = (entity, context) -> {
                try {
                    // The ROWID is the first selected column; reading it by position avoids name clashes.
                    entities.put(context.getResultSet().getString(1), entity);
                } catch (SQLException e) {
                    throw new DataAccessException("Error reading ROWID of batch reload: " + e.getMessage(), e);
                }
            };
        }

        @Override
        public void bindParameters(BindableParametersStoredQuery.Binder binder) {
            for (String rowId : rowIds) {
                binder.bindOne(ROW_ID_BINDING, rowId);
            }
        }

        @Override
        public boolean hasResultConsumer() {
            return true;
        }

        @Override
        public <RT1> Optional<RT1> getParameterInRole(String role, Class<RT1> type) {
            if (SqlResultConsumer.ROLE.equals(role) && type.isInstance(resultConsumer)) {
                return Optional.of(type.cast(resultConsumer));
            }
            return super.getParameterInRole(role, type);
        }
    }

    private static final class RowIdQueryParameterBinding implements QueryParameterBinding {
        @Override
        public DataType getDataType() {
            return DataType.STRING;
        }
    }
}
