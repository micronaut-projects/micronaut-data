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
package io.micronaut.data.age.r2dbc.operations;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.reactive.ReactorConnectionOperations;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.graph.model.query.builder.AgeStatements;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.graph.runtime.GraphResult;
import io.micronaut.data.graph.runtime.ReactiveGraphSession;
import io.micronaut.data.graph.runtime.age.AgeConfiguration;
import io.micronaut.data.graph.runtime.age.AgeGraphTenantResolver;
import io.micronaut.data.graph.runtime.age.AgeParameters;
import io.micronaut.data.graph.runtime.age.Agtype;
import io.micronaut.data.graph.runtime.operations.AbstractReactiveGraphRepositoryOperations;
import io.micronaut.data.graph.runtime.operations.GraphWriteTransaction;
import io.micronaut.data.r2dbc.transaction.R2dbcReactorTransactionOperations;
import io.micronaut.json.JsonMapper;
import io.r2dbc.postgresql.codec.PostgresqlObjectId;
import io.r2dbc.spi.ColumnMetadata;
import io.r2dbc.spi.Connection;
import io.r2dbc.spi.Parameters;
import io.r2dbc.spi.R2dbcException;
import io.r2dbc.spi.Statement;
import io.r2dbc.spi.Wrapped;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Runs Apache AGE statements on the reactive connections of an R2DBC connection factory, within the current reactive
 * transaction when there is one. AGE is loaded on each physical connection before its first statement. Writes of
 * entities, which run several statements, run in a transaction of their own when none is active.
 *
 * <p>The graph of an operation is that of the current tenant when there is an {@link AgeGraphTenantResolver}, else
 * the configured graph of the connection factory. The tenant is resolved when the operation is subscribed to, within
 * the context propagated through the Reactor context, or else that of the subscribing thread.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class DefaultAgeReactorRepositoryOperations extends AbstractReactiveGraphRepositoryOperations implements AgeReactorRepositoryOperations {

    /**
     * The session setting that records that AGE is loaded on a connection and its catalog on the search path. Its
     * value is the start time of the transaction that set it, which tells a setting the current transaction made,
     * and may still roll back, from one an earlier transaction committed.
     */
    static final String PREPARED_SETTING = "micronaut.age.prepared";

    /**
     * The prefix of the setting, local to the transaction, that says the transaction created a graph. The catalog
     * row cannot tell: it carries the identifier of the savepoint's subtransaction, not of the transaction.
     */
    static final String CREATED_SETTING_PREFIX = "micronaut.age_created_";

    /**
     * Puts the AGE catalog last on the search path, unless it is on it: the agtype operators Cypher writes use
     * resolve through the search path, and ag_catalog goes last so that unqualified DDL run on the same pooled
     * connection later still lands in the first schema of the path.
     */
    static final String SEARCH_PATH = "SELECT set_config('search_path', concat_ws(', ', nullif(current_setting('search_path'), ''), 'ag_catalog'), false)"
        + " WHERE 'ag_catalog' <> ALL (current_schemas(false))";

    /**
     * The prefix of the session settings that record that the indexes of a tenant graph were created on a connection
     * inside a transaction. Their values work as that of {@link #PREPARED_SETTING} does.
     */
    private static final String INDEXED_SETTING = "micronaut.age.indexed.g";

    private static final Logger LOG = LoggerFactory.getLogger(DefaultAgeReactorRepositoryOperations.class);
    private static final int ABSENT = 0;
    private static final int CURRENT_TRANSACTION = 1;
    private static final int COMMITTED = 2;
    private static final String SESSION_STATE_QUERY = "SELECT CASE WHEN coalesce(current_setting($1, true), '') = '' THEN " + ABSENT
        + " WHEN coalesce(current_setting($1, true), '') = transaction_timestamp()::text THEN " + CURRENT_TRANSACTION
        + " ELSE " + COMMITTED + " END";
    private static final String MARK_SESSION = "SELECT set_config($1, transaction_timestamp()::text, false)";
    private static final String CREATE_GRAPH = "SELECT ag_catalog.create_graph($1)";
    private static final String SAVEPOINT = "micronaut_age_create_graph";
    private static final String INDEX_SAVEPOINT = "micronaut_age_create_indexes";

    private final ReactorConnectionOperations<Connection> connectionOperations;
    private final R2dbcReactorTransactionOperations transactionOperations;
    private final JsonMapper jsonMapper;
    private final String defaultGraph;
    private final @Nullable AgeGraphTenantResolver tenantResolver;
    private final boolean createExtension;
    private final boolean createGraph;
    private final boolean createTenantGraphs;
    /**
     * The physical connections AGE is loaded on, for good: the loading was committed.
     */
    private final Set<Connection> preparedConnections = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /**
     * The graphs known to exist for good: created outside a transaction, or seen committed.
     */
    private final Set<String> readyGraphs = ConcurrentHashMap.newKeySet();
    private final Set<String> configuredGraphs;
    // An immutable list, replaced whole, so a volatile reference publishes it safely
    @SuppressWarnings("java:S3077")
    private volatile List<String> indexStatements = List.of();

    DefaultAgeReactorRepositoryOperations(DefaultAgeR2dbcRepositoryOperations operations,
                                          ReactorConnectionOperations<Connection> connectionOperations,
                                          R2dbcReactorTransactionOperations transactionOperations,
                                          JsonMapper jsonMapper,
                                          String defaultGraph,
                                          AgeConfiguration configuration,
                                          @Nullable AgeGraphTenantResolver tenantResolver) {
        super(operations);
        this.connectionOperations = connectionOperations;
        this.transactionOperations = transactionOperations;
        this.jsonMapper = jsonMapper;
        this.defaultGraph = defaultGraph;
        this.configuredGraphs = configuration.configuredGraphs();
        this.tenantResolver = tenantResolver;
        this.createExtension = configuration.isCreateExtension();
        this.createGraph = configuration.isCreateGraph();
        this.createTenantGraphs = configuration.isCreateTenantGraphs();
    }

    /**
     * Creates the vertex label tables and indexes of entities in the configured graph, and keeps the statements to
     * create them in each tenant graph on its first use.
     *
     * @param statements The statements built for the entities
     * @return Completes when the indexes exist
     */
    Mono<Void> createIndexes(List<String> statements) {
        if (statements.isEmpty()) {
            return Mono.empty();
        }
        return Mono.defer(() -> {
            this.indexStatements = List.copyOf(statements);
            // A graph used before now has not had these statements run on it
            this.readyGraphs.clear();
            return connectionOperations.withConnectionMono(ConnectionDefinition.DEFAULT,
                status -> prepare(status.getConnection(), defaultGraph).then(createIndexes(status.getConnection(), defaultGraph)));
        }).onErrorMap(R2dbcException.class, e -> new DataAccessException("Error creating the indexes of graph [" + defaultGraph + "]: " + e.getMessage(), e));
    }

    private Mono<Void> createIndexes(Connection connection, String graph) {
        return Flux.fromIterable(indexStatements)
            .concatMap(sql -> {
                String forGraph = AgeStatements.forGraph(sql, graph);
                if (LOG.isDebugEnabled()) {
                    LOG.debug("Creating an Apache AGE index: {}", forGraph);
                }
                return execute(connection, forGraph);
            })
            .then();
    }

    /**
     * Whether a graph needs the indexes created at startup, which only cover the configured graph.
     */
    private boolean hasTenantIndexes(String graph) {
        return !indexStatements.isEmpty() && !graph.equals(defaultGraph);
    }

    /**
     * The graph of the current tenant, or the configured graph when there is no tenant.
     */
    private String currentGraph(ContextView context) {
        if (tenantResolver == null) {
            return defaultGraph;
        }
        // The request of an operation subscribed to from an asynchronous callback is in the Reactor context only
        String tenantGraph = ReactorPropagation.findPropagatedContext(context)
            .orElseGet(PropagatedContext::getOrEmpty)
            .propagate(tenantResolver::resolveTenantGraph);
        return tenantGraph == null ? defaultGraph : AgeStatements.validateTenantGraphName(tenantGraph, configuredGraphs);
    }

    @Override
    protected <R> Mono<R> withSessionMono(AnnotationMetadata annotationMetadata, Function<ReactiveGraphSession, Mono<R>> work) {
        // The tenant is resolved on subscription, once, so that the queries of one operation run on one graph
        return Mono.deferContextual(context -> {
            String graph = currentGraph(context);
            return connectionOperations.withConnectionMono(
                ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
                status -> prepare(status.getConnection(), graph).then(Mono.defer(() -> work.apply(new Session(status.getConnection(), graph))))
            );
        });
    }

    @Override
    protected <R> Flux<R> withSessionFlux(AnnotationMetadata annotationMetadata, Function<ReactiveGraphSession, Flux<R>> work) {
        return Flux.deferContextual(context -> {
            String graph = currentGraph(context);
            return connectionOperations.withConnectionFlux(
                ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
                status -> prepare(status.getConnection(), graph).thenMany(Flux.defer(() -> work.apply(new Session(status.getConnection(), graph))))
            );
        });
    }

    @Override
    protected <R> Mono<R> withTransactionMono(AnnotationMetadata annotationMetadata, Function<ReactiveGraphSession, Mono<R>> work) {
        // Joins the transaction of the Reactor context, or begins one so that the statements of the write commit or roll back together
        return Mono.deferContextual(context -> {
            String graph = currentGraph(context);
            return transactionOperations.withTransactionMono(GraphWriteTransaction.of(annotationMetadata),
                status -> prepare(status.getConnection(), graph).then(Mono.defer(() -> work.apply(new Session(status.getConnection(), graph)))));
        });
    }

    @Override
    protected <R> Flux<R> withTransactionFlux(AnnotationMetadata annotationMetadata, Function<ReactiveGraphSession, Flux<R>> work) {
        return Flux.deferContextual(context -> {
            String graph = currentGraph(context);
            return transactionOperations.withTransactionFlux(GraphWriteTransaction.of(annotationMetadata),
                status -> prepare(status.getConnection(), graph).thenMany(Flux.defer(() -> work.apply(new Session(status.getConnection(), graph)))));
        });
    }

    /**
     * Loads AGE on the connection, once per physical connection, and creates the graph on first use if allowed.
     */
    private Mono<Void> prepare(Connection connection, String graph) {
        Mono<Void> prepare = loadAge(connection);
        if (createGraph || !graph.equals(defaultGraph)) {
            prepare = prepare.then(Mono.defer(() -> readyGraphs.contains(graph) ? Mono.<Void>empty() : ensureGraph(connection, graph)));
        }
        return prepare.onErrorMap(R2dbcException.class, e -> new DataAccessException("Error preparing Apache AGE graph [" + graph + "]: " + e.getMessage(), e));
    }

    /**
     * Loads AGE on a connection and puts its catalog on the search path, unless the session has them already:
     * a pooled connection keeps both across checkouts, and records that it does in the session setting
     * {@value #PREPARED_SETTING}, which a transaction that rolls back reverts along with the search path. A
     * connection is only remembered as prepared once the setting is committed, so that a connection that runs
     * several transactions, one after the other, is prepared again after one that rolled the loading back.
     */
    private Mono<Void> loadAge(Connection connection) {
        return Mono.defer(() -> {
            Connection physical = physicalConnection(connection);
            if (preparedConnections.contains(physical)) {
                return searchPath(connection);
            }
            boolean autoCommit = connection.isAutoCommit();
            return preparation(connection).flatMap(state -> switch (state) {
                case COMMITTED -> Mono.<Void>fromRunnable(() -> preparedConnections.add(physical)).then(searchPath(connection));
                // Set by this transaction, which may yet roll it back: checked again by the next operation
                case CURRENT_TRANSACTION -> searchPath(connection);
                default -> load(connection).then(Mono.<Void>fromRunnable(() -> {
                    if (autoCommit) {
                        // Committed at once
                        preparedConnections.add(physical);
                    }
                }));
            });
        });
    }

    /**
     * The {@code SCHEMA} multi-tenancy mode sets the search path of each operation of a tenant to the tenant schema,
     * which drops the AGE catalog from a connection that has it loaded: the catalog goes back on the path.
     */
    private Mono<Void> searchPath(Connection connection) {
        return tenantResolver == null ? Mono.empty() : execute(connection, SEARCH_PATH);
    }

    private Mono<Void> load(Connection connection) {
        LOG.debug("Loading Apache AGE on a connection");
        Mono<Void> load = Mono.empty();
        if (createExtension) {
            load = load.then(execute(connection, "CREATE EXTENSION IF NOT EXISTS age"));
        }
        return load.then(execute(connection, "LOAD 'age'"))
            .then(execute(connection, SEARCH_PATH))
            .then(execute(connection, MARK_SESSION, PREPARED_SETTING));
    }

    /**
     * @return {@link #ABSENT} when AGE is not loaded on the session, {@link #CURRENT_TRANSACTION} when the current
     * transaction loaded it, or {@link #COMMITTED} when an earlier transaction did
     */
    private static Mono<Integer> preparation(Connection connection) {
        return sessionState(connection, PREPARED_SETTING);
    }

    /**
     * @return {@link #ABSENT} when the session does not have the setting, {@link #CURRENT_TRANSACTION} when the current
     * transaction set it, or {@link #COMMITTED} when an earlier transaction did
     */
    private static Mono<Integer> sessionState(Connection connection, String setting) {
        return first(connection, SESSION_STATE_QUERY, setting).defaultIfEmpty(ABSENT);
    }

    /**
     * The connection a pool wrapper wraps, which outlives the wrapper handed out for one checkout.
     *
     * @param connection The connection
     * @return The underlying connection, or the connection itself when it wraps none
     */
    private static Connection physicalConnection(Connection connection) {
        Connection current = connection;
        while (current instanceof Wrapped<?> wrapped && wrapped.unwrap() instanceof Connection unwrapped) {
            current = unwrapped;
        }
        return current;
    }

    /**
     * Creates the graph on the connection of the operation, so that no second connection is needed while the
     * operation holds one. Outside a transaction the graph is created at once, on the connection of each first
     * operation: a creation is not shared between operations, as an operation that is cancelled releases its
     * connection, and the concurrent creations of the first operations are told apart as those of several instances
     * are. Inside a transaction it is created with the transaction, so that a rollback undoes it and the next operation
     * creates it again. The graph is ready once it exists and, for a tenant graph, its indexes do.
     */
    private Mono<Void> ensureGraph(Connection connection, String graph) {
        if (!connection.isAutoCommit()) {
            return ensureGraphInTransaction(connection, graph);
        }
        Mono<Void> exists = mayCreate(graph) ? createGraph(connection, graph) : requireGraph(connection, graph);
        return exists
            .then(Mono.defer(() -> hasTenantIndexes(graph) ? createIndexes(connection, graph) : Mono.<Void>empty()))
            .then(Mono.fromRunnable(() -> readyGraphs.add(graph)));
    }

    private Mono<Void> ensureGraphInTransaction(Connection connection, String graph) {
        return graphState(connection, graph).flatMap(state -> {
            Mono<Void> exists = state == ABSENT ? createGraphInTransaction(connection, graph) : Mono.empty();
            return exists.then(Mono.defer(() -> {
                if (hasTenantIndexes(graph)) {
                    return createIndexesInTransaction(connection, graph);
                }
                return state == COMMITTED ? Mono.<Void>fromRunnable(() -> readyGraphs.add(graph)) : Mono.<Void>empty();
            }));
        });
    }

    /**
     * Creates the indexes of a tenant graph with the current transaction, once per transaction, with a session setting
     * that a rollback reverts recording that it did. The graph is only ready once a later transaction of the session
     * sees that setting committed. An advisory lock makes the first transactions take turns, as the JDBC operations do.
     */
    private Mono<Void> createIndexesInTransaction(Connection connection, String graph) {
        String setting = INDEXED_SETTING + HexFormat.of().formatHex(graph.getBytes(StandardCharsets.UTF_8));
        return sessionState(connection, setting).flatMap(state -> {
            if (state == COMMITTED) {
                readyGraphs.add(graph);
            }
            if (state != ABSENT) {
                return Mono.<Void>empty();
            }
            // A savepoint keeps the transaction usable when the indexes cannot be created
            return Mono.from(connection.createSavepoint(INDEX_SAVEPOINT))
                .then(Mono.defer(() -> execute(connection, "SELECT pg_advisory_xact_lock(hashtext($1))", setting)))
                .then(Mono.defer(() -> createIndexes(connection, graph)))
                .then(Mono.defer(() -> execute(connection, MARK_SESSION, setting)))
                .then(Mono.defer(() -> Mono.from(connection.releaseSavepoint(INDEX_SAVEPOINT))))
                .onErrorResume(R2dbcException.class, e -> Mono.from(connection.rollbackTransactionToSavepoint(INDEX_SAVEPOINT)).then(Mono.error(e)));
        });
    }

    private Mono<Void> createGraphInTransaction(Connection connection, String graph) {
        // A savepoint keeps the transaction usable when another transaction creates the graph at the same time
        return !mayCreate(graph) ? Mono.<Void>error(tenantGraphAbsent(graph)) : Mono.from(connection.createSavepoint(SAVEPOINT))
                .then(Mono.defer(() -> {
                    LOG.debug("Creating Apache AGE graph [{}]", graph);
                    return execute(connection, CREATE_GRAPH, graph);
                }))
                .then(Mono.defer(() -> execute(connection, "SELECT set_config($1, 'true', true)", CREATED_SETTING_PREFIX + graph)))
                .then(Mono.defer(() -> Mono.from(connection.releaseSavepoint(SAVEPOINT))))
                .onErrorResume(R2dbcException.class, e -> Mono.from(connection.rollbackTransactionToSavepoint(SAVEPOINT))
                    .then(graphState(connection, graph))
                    .flatMap(after -> {
                        if (after == ABSENT) {
                            return Mono.error(e);
                        }
                        LOG.debug("Apache AGE graph [{}] was created by another transaction: {}", graph, e.getMessage());
                        return Mono.empty();
                    }));
    }

    /**
     * Whether a graph that does not exist may be created: tenant graphs have a setting of their own, as tenant ids may
     * come from requests.
     */
    private boolean mayCreate(String graph) {
        return graph.equals(defaultGraph) || createTenantGraphs;
    }

    private static Mono<Void> requireGraph(Connection connection, String graph) {
        return graphExists(connection, graph).flatMap(exists -> exists ? Mono.<Void>empty() : Mono.<Void>error(tenantGraphAbsent(graph)));
    }

    private static DataAccessException tenantGraphAbsent(String graph) {
        return new DataAccessException("Apache AGE graph [" + graph + "] of the current tenant does not exist. Create it, or set "
            + AgeConfiguration.PREFIX + ".create-tenant-graphs to true if tenant ids are trusted");
    }

    /**
     * @return {@link #ABSENT} when the graph does not exist for the current transaction, {@link #CURRENT_TRANSACTION}
     * when the current transaction created it, or {@link #COMMITTED} when it exists for good. The marker covers a
     * graph created here, in a savepoint, and the transaction of the catalog row one that the application created.
     */
    private static Mono<Integer> graphState(Connection connection, String graph) {
        return first(connection, "SELECT CASE WHEN current_setting($1, true) = 'true'"
            + " OR xmin::text = (txid_current_if_assigned() % 4294967296)::text THEN " + CURRENT_TRANSACTION
            + " ELSE " + COMMITTED + " END FROM ag_catalog.ag_graph WHERE name = $2", CREATED_SETTING_PREFIX + graph, graph).defaultIfEmpty(ABSENT);
    }

    private static Mono<Integer> first(Connection connection, String sql, String... parameters) {
        // Every row is read, so that the statement completes before the next one runs on the connection
        return Flux.from(statement(connection, sql, parameters).execute())
            .concatMap(result -> result.map((row, metadata) -> row.get(0, Integer.class)))
            .collectList()
            .flatMap(values -> values.isEmpty() ? Mono.empty() : Mono.justOrEmpty(values.get(0)));
    }

    /**
     * Creates a graph unless it exists. Another instance may create it between the check and the call, in which
     * case the call fails on the schema or the catalog row the other instance created: the failure is tolerated
     * when the graph exists afterwards.
     *
     * @param connection A connection in auto-commit mode
     * @param graph      The graph name, a validated identifier
     * @return Completes when the graph exists, or fails when it can neither be created nor found
     */
    static Mono<Void> createGraph(Connection connection, String graph) {
        return graphExists(connection, graph).flatMap(exists -> {
            if (exists) {
                return Mono.empty();
            }
            LOG.debug("Creating Apache AGE graph [{}]", graph);
            return execute(connection, CREATE_GRAPH, graph)
                .onErrorResume(R2dbcException.class, e -> graphExists(connection, graph).flatMap(found -> {
                    if (!found) {
                        return Mono.error(e);
                    }
                    LOG.debug("Apache AGE graph [{}] was created by another instance: {}", graph, e.getMessage());
                    return Mono.empty();
                }));
        });
    }

    private static Mono<Boolean> graphExists(Connection connection, String graph) {
        return Flux.from(statement(connection, "SELECT 1 FROM ag_catalog.ag_graph WHERE name = $1", graph).execute())
            .flatMap(result -> result.map((row, metadata) -> Boolean.TRUE))
            .collectList()
            .map(rows -> !rows.isEmpty());
    }

    private static Mono<Void> execute(Connection connection, String sql, String... parameters) {
        return Flux.from(statement(connection, sql, parameters).execute())
            .concatMap(result -> result.getRowsUpdated())
            .then();
    }

    private static Statement statement(Connection connection, String sql, String... parameters) {
        Statement statement = connection.createStatement(sql);
        for (int i = 0; i < parameters.length; i++) {
            statement.bind(i, parameters[i]);
        }
        return statement;
    }

    /**
     * Runs statements built by the AGE query builder, whose result columns carry the names of the columns of their
     * Cypher query.
     */
    private final class Session implements ReactiveGraphSession {

        private final Connection connection;
        private final String graph;

        private Session(Connection connection, String graph) {
            this.connection = connection;
            this.graph = graph;
        }

        @Override
        public Flux<GraphRecord> stream(String query, Map<String, Object> parameters) {
            String sql = AgeStatements.forGraph(query, graph);
            int marker = AgeStatements.parameterMarker(sql);
            boolean takesParameters = marker >= 0;
            String r2dbcSql = takesParameters ? sql.substring(0, marker) + "$1" + sql.substring(marker + 1) : sql;
            return Flux.defer(() -> {
                if (LOG.isTraceEnabled()) {
                    // Parameter values may hold personal data, so they are logged at TRACE only
                    LOG.trace("Executing reactive Cypher on Apache AGE: {} with parameters {}", r2dbcSql, parameters);
                } else if (LOG.isDebugEnabled()) {
                    LOG.debug("Executing reactive Cypher on Apache AGE: {}", r2dbcSql);
                }
                Statement statement = connection.createStatement(r2dbcSql);
                if (takesParameters) {
                    // Unspecified, so that PostgreSQL reads the JSON text as the agtype argument of cypher()
                    statement.bind(0, Parameters.in(PostgresqlObjectId.UNSPECIFIED, AgeParameters.write(jsonMapper, parameters)));
                }
                return Flux.from(statement.execute())
                    .concatMap(result -> result.map((row, metadata) -> {
                        List<? extends ColumnMetadata> columnMetadatas = metadata.getColumnMetadatas();
                        List<String> columns = new ArrayList<>(columnMetadatas.size());
                        List<@Nullable Object> values = new ArrayList<>(columnMetadatas.size());
                        for (int i = 0; i < columnMetadatas.size(); i++) {
                            columns.add(columnMetadatas.get(i).getName());
                            values.add(Agtype.parse(row.get(i, String.class)));
                        }
                        return new GraphRecord(columns, values);
                    }));
            }).onErrorMap(R2dbcException.class, e -> {
                String message = "Error executing Cypher query on Apache AGE [" + r2dbcSql + "]: " + e.getMessage();
                return isConcurrentUpdate(e) ? new OptimisticLockException(message, e) : new DataAccessException(message, e);
            });
        }

        /**
         * Whether a statement failed because the vertex or edge it writes was updated or deleted by a transaction
         * that committed while the statement waited for its lock, as the JDBC operations check.
         *
         * @param e The error
         * @return Whether the error is a concurrent update
         */
        private static boolean isConcurrentUpdate(R2dbcException e) {
            String message = e.getMessage();
            return message != null && (message.contains("Entity failed to be updated") || message.contains("Entity could not be locked for updating"));
        }

        @Override
        public Mono<GraphResult> run(String query, Map<String, Object> parameters) {
            return stream(query, parameters).collectList().map(records -> new GraphResult(records, -1));
        }
    }
}
