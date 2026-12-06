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
package io.micronaut.data.oracle.graph.r2dbc.operations;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.reactive.ReactorConnectionOperations;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.model.query.builder.OracleGraphQueryBuilder;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.graph.runtime.GraphResult;
import io.micronaut.data.graph.runtime.ReactiveGraphSession;
import io.micronaut.data.graph.runtime.operations.AbstractReactiveGraphRepositoryOperations;
import io.micronaut.data.graph.runtime.oracle.OracleGraphRows;
import io.micronaut.data.graph.runtime.oracle.OracleGraphSql;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.operations.reactive.ReactorReactiveRepositoryOperations;
import io.micronaut.data.runtime.operations.internal.sql.SqlPreparedQuery;
import io.micronaut.json.JsonMapper;
import io.r2dbc.spi.ColumnMetadata;
import io.r2dbc.spi.Connection;
import io.r2dbc.spi.R2dbcException;
import io.r2dbc.spi.Row;
import io.r2dbc.spi.RowMetadata;
import io.r2dbc.spi.Statement;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Runs Oracle property graph queries on the reactive connections of an R2DBC connection factory, within the current
 * reactive transaction when there is one. Nodes are written to their vertex tables with SQL through Micronaut Data
 * R2DBC, in the same connection and transaction.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class DefaultOracleGraphReactorRepositoryOperations extends AbstractReactiveGraphRepositoryOperations implements OracleGraphReactorRepositoryOperations {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultOracleGraphReactorRepositoryOperations.class);
    private static final String DECLARE_METHOD = "Declare a query method on the Oracle graph repository instead";

    private final ReactorConnectionOperations<Connection> connectionOperations;
    private final ReactorReactiveRepositoryOperations r2dbcOperations;
    private final JsonMapper jsonMapper;

    DefaultOracleGraphReactorRepositoryOperations(DefaultOracleGraphR2dbcRepositoryOperations operations,
                                                  ReactorConnectionOperations<Connection> connectionOperations,
                                                  ReactorReactiveRepositoryOperations r2dbcOperations,
                                                  JsonMapper jsonMapper) {
        super(operations);
        this.connectionOperations = connectionOperations;
        this.r2dbcOperations = r2dbcOperations;
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected <R> Mono<R> withSessionMono(AnnotationMetadata annotationMetadata, Function<ReactiveGraphSession, Mono<R>> work) {
        return connectionOperations.withConnectionMono(
            ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
            status -> work.apply(new Session(status.getConnection(), jsonMapper))
        );
    }

    @Override
    protected <R> Flux<R> withSessionFlux(AnnotationMetadata annotationMetadata, Function<ReactiveGraphSession, Flux<R>> work) {
        return connectionOperations.withConnectionFlux(
            ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
            status -> work.apply(new Session(status.getConnection(), jsonMapper))
        );
    }

    @Override
    public <T> Mono<T> findOne(Class<T> type, Object id) {
        return Mono.error(new UnsupportedOperationException(DECLARE_METHOD));
    }

    @Override
    public <T> Flux<T> findAll(PagedQuery<T> pagedQuery) {
        return Flux.error(new UnsupportedOperationException(DECLARE_METHOD));
    }

    @Override
    public <T> Mono<Long> count(PagedQuery<T> pagedQuery) {
        return Mono.error(new UnsupportedOperationException(DECLARE_METHOD));
    }

    @Override
    public <R> Mono<Page<R>> findPage(PagedQuery<R> pagedQuery) {
        if (pagedQuery instanceof PreparedQuery<?, ?> preparedQuery) {
            // A finder with a Pageable, compiled to a graph query: its own query reads the page, and the interceptor
            // runs its count query
            @SuppressWarnings("unchecked")
            PreparedQuery<Object, R> query = (PreparedQuery<Object, R>) preparedQuery;
            return findAll(query).collectList().map(content -> Page.of(content, pagedQuery.getPageable(), null));
        }
        return Mono.error(new UnsupportedOperationException(DECLARE_METHOD));
    }

    // Writes run as SQL on the vertex tables through Micronaut Data R2DBC, in the same connection and transaction.
    // Schemaless properties go to a JSON column, so a key that names a declared column is rejected up front

    @Override
    public <T> Mono<T> persist(InsertOperation<T> operation) {
        return Mono.defer(() -> {
            OracleGraphQueryBuilder.checkVertexWrite(operations.getEntity(operation.getRootEntity()), operation.getEntity());
            checkDynamicAttributes(operation.getRootEntity(), List.of(operation.getEntity()));
            return r2dbcOperations.persist(operation);
        });
    }

    @Override
    public <T> Flux<T> persistAll(InsertBatchOperation<T> operation) {
        return Flux.defer(() -> {
            checkVertexWrites(operation.getRootEntity(), operation);
            checkDynamicAttributes(operation.getRootEntity(), operation);
            return r2dbcOperations.persistAll(operation);
        });
    }

    @Override
    public <T> Mono<T> update(UpdateOperation<T> operation) {
        return Mono.defer(() -> {
            OracleGraphQueryBuilder.checkVertexWrite(operations.getEntity(operation.getRootEntity()), operation.getEntity());
            checkDynamicAttributes(operation.getRootEntity(), List.of(operation.getEntity()));
            return r2dbcOperations.update(operation);
        });
    }

    @Override
    public <T> Flux<T> updateAll(UpdateBatchOperation<T> operation) {
        return Flux.defer(() -> {
            checkVertexWrites(operation.getRootEntity(), operation);
            checkDynamicAttributes(operation.getRootEntity(), operation);
            return r2dbcOperations.updateAll(operation);
        });
    }

    private void checkVertexWrites(Class<?> rootEntity, Iterable<?> nodes) {
        RuntimePersistentEntity<?> entity = operations.getEntity(rootEntity);
        for (Object node : nodes) {
            if (rootEntity.isInstance(node)) {
                OracleGraphQueryBuilder.checkVertexWrite(entity, node);
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void checkReturningWrite(PreparedQuery<?, ?> preparedQuery) {
        Class rootEntity = preparedQuery.getRootEntity();
        OracleGraphSql.checkWrite(preparedQuery, operations.getEntity(rootEntity), node -> checkDynamicAttributes(rootEntity, List.of(node)));
    }

    @Override
    public <T> Mono<Number> delete(DeleteOperation<T> operation) {
        return r2dbcOperations.delete(operation);
    }

    @Override
    public <T> Mono<Number> deleteAll(DeleteBatchOperation<T> operation) {
        return r2dbcOperations.deleteAll(operation);
    }

    @Override
    public Mono<Number> executeUpdate(PreparedQuery<?, Number> preparedQuery) {
        return r2dbcOperations.executeUpdate(preparedQuery);
    }

    @Override
    public Mono<Number> executeDelete(PreparedQuery<?, Number> preparedQuery) {
        return r2dbcOperations.executeDelete(preparedQuery);
    }

    @Override
    public <R> Flux<R> execute(PreparedQuery<?, R> preparedQuery) {
        // The returning writes, which OracleGraphSql prepared as SQL: a graph query takes the graph session
        if (!(preparedQuery instanceof SqlPreparedQuery<?, ?>)) {
            return super.execute(preparedQuery);
        }
        return Flux.defer(() -> {
            checkReturningWrite(preparedQuery);
            return r2dbcOperations.execute(preparedQuery);
        });
    }

    @Override
    public <E, R> Mono<R> deleteReturning(DeleteReturningOperation<E, R> operation) {
        return Mono.from(r2dbcOperations.deleteReturning(operation));
    }

    @Override
    public <E, R> Flux<R> deleteAllReturning(DeleteReturningBatchOperation<E, R> operation) {
        return Flux.from(r2dbcOperations.deleteAllReturning(operation));
    }

    /**
     * Runs SQL/PGQ queries on a connection, decoding each row as the driver returns it.
     *
     * @param connection The connection
     * @param jsonMapper Reads the JSON of schemaless properties
     */
    private record Session(Connection connection, JsonMapper jsonMapper) implements ReactiveGraphSession {

        @Override
        public Flux<GraphRecord> stream(String query, Map<String, Object> parameters) {
            return Flux.defer(() -> {
                OracleGraphRows.Expanded expanded = OracleGraphRows.expand(query, parameters);
                return execute(expanded)
                    // The expanded query is the one that ran: collection parameters were spread over several bind variables
                    .onErrorMap(R2dbcException.class, e -> new DataAccessException("Error executing Oracle graph query [" + expanded.query() + "]: " + e.getMessage(), e));
            });
        }

        private Flux<GraphRecord> execute(OracleGraphRows.Expanded expanded) {
            return Flux.defer(() -> {
                if (LOG.isTraceEnabled()) {
                    // Parameter values may hold personal data, so they are logged at TRACE only
                    LOG.trace("Executing reactive Oracle graph query: {} with parameters {}", expanded.query(), expanded.parameters());
                } else if (LOG.isDebugEnabled()) {
                    LOG.debug("Executing reactive Oracle graph query: {}", expanded.query());
                }
                Statement statement = connection.createStatement(expanded.query());
                bind(statement, expanded.parameters());
                Flux<Columns> rows = Flux.from(statement.execute()).concatMap(result -> {
                    AtomicReference<@Nullable ColumnLayout> layoutRef = new AtomicReference<>();
                    return result.map((row, metadata) -> {
                        ColumnLayout layout = layoutRef.get();
                        if (layout == null) {
                            layout = ColumnLayout.of(metadata);
                            layoutRef.set(layout);
                        }
                        return read(row, layout);
                    });
                });
                return rows.switchOnFirst((first, all) -> {
                    Columns firstRow = first.get();
                    if (firstRow != null && firstRow.names().contains(OracleGraphQueryBuilder.PATH_MATCH_COLUMN)) {
                        // A path is made of the rows of its steps, which the columns of the rows tell apart
                        return all.collectList().flatMapIterable(this::decodePaths);
                    }
                    AtomicInteger rowIndex = new AtomicInteger();
                    return all.map(row -> OracleGraphRows.decodeRow(jsonMapper, row.names(), row.values(), rowIndex.getAndIncrement()));
                });
            });
        }

        private static void bind(Statement statement, List<@Nullable Object> values) {
            for (int i = 0; i < values.size(); i++) {
                Object value = values.get(i);
                if (value == null) {
                    // Oracle R2DBC binds an untyped null whatever the class, as JDBC does with setNull(Types.NULL),
                    // so a null compared with a NUMBER column is not sent as a VARCHAR
                    statement.bindNull(i, Object.class);
                } else {
                    statement.bind(i, value);
                }
            }
        }

        private static Columns read(Row row, ColumnLayout layout) {
            List<@Nullable Object> values = new ArrayList<>(layout.size());
            for (int i = 0; i < layout.size(); i++) {
                values.add(switch (layout.kinds.get(i)) {
                    case JSON -> row.get(i, String.class);
                    case BLOB -> readBlob(row, i);
                    case CLOB -> row.get(i, String.class);
                    case VALUE -> normalize(row.get(i));
                });
            }
            return new Columns(layout.names, values);
        }

        private static @Nullable Object readBlob(Row row, int index) {
            ByteBuffer buffer = row.get(index, ByteBuffer.class);
            if (buffer == null) {
                return null;
            }
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        }

        private List<GraphRecord> decodePaths(List<Columns> rows) {
            return rows.isEmpty() ? List.of() : OracleGraphRows.decode(jsonMapper, rows.get(0).names(), rows.stream().map(Columns::values).toList());
        }

        /**
         * Reads DATE and TIMESTAMP columns as the JDBC operations do. The R2DBC driver returns them as
         * {@link LocalDateTime} where JDBC returns a {@link Timestamp}, which converts to every temporal property type,
         * {@link java.time.Instant} and {@link java.util.Date} included.
         */
        private static @Nullable Object normalize(@Nullable Object value) {
            return value instanceof LocalDateTime dateTime ? Timestamp.valueOf(dateTime) : value;
        }

        @Override
        public Mono<GraphResult> run(String query, Map<String, Object> parameters) {
            return stream(query, parameters).collectList().map(records -> new GraphResult(records, -1));
        }

        private enum ColumnKind {
            VALUE, JSON, BLOB, CLOB
        }

        private record ColumnLayout(List<String> names, List<ColumnKind> kinds) {
            static ColumnLayout of(RowMetadata metadata) {
                List<? extends ColumnMetadata> columnMetadatas = metadata.getColumnMetadatas();
                int count = columnMetadatas.size();
                List<String> names = new ArrayList<>(count);
                ColumnKind[] kinds = new ColumnKind[count];
                for (int i = 0; i < count; i++) {
                    ColumnMetadata column = columnMetadatas.get(i);
                    String name = column.getName();
                    names.add(name);
                    if (OracleGraphRows.isJsonText(name)) {
                        kinds[i] = ColumnKind.JSON;
                    } else {
                        String typeName = column.getType().getName().toUpperCase(Locale.ENGLISH);
                        if ("BLOB".equals(typeName)) {
                            kinds[i] = ColumnKind.BLOB;
                        } else if ("CLOB".equals(typeName) || "NCLOB".equals(typeName)) {
                            kinds[i] = ColumnKind.CLOB;
                        } else {
                            kinds[i] = ColumnKind.VALUE;
                        }
                    }
                }
                return new ColumnLayout(List.copyOf(names), List.of(kinds));
            }

            int size() {
                return kinds.size();
            }
        }
    }

    /**
     * The columns of a row.
     *
     * @param names  The names of the columns
     * @param values The values of the columns
     */
    private record Columns(List<String> names, List<@Nullable Object> values) {
    }
}
