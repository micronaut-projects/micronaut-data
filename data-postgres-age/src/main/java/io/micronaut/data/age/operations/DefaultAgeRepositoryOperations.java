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
package io.micronaut.data.age.operations;

import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.model.query.builder.AgeCypherQueryBuilder;
import io.micronaut.data.graph.model.query.builder.AgeStatements;
import io.micronaut.json.JsonMapper;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.graph.runtime.GraphResult;
import io.micronaut.data.graph.runtime.GraphSession;
import io.micronaut.data.graph.runtime.GraphValueEncoderRegistrar;
import io.micronaut.data.graph.runtime.serde.GraphSerde;
import io.micronaut.data.graph.runtime.GraphValueEncoders;
import io.micronaut.data.graph.runtime.age.AgeConfiguration;
import io.micronaut.data.graph.runtime.age.AgeGraphTenantResolver;
import io.micronaut.data.graph.runtime.age.AgeParameters;
import io.micronaut.data.graph.runtime.age.AgeSupport;
import io.micronaut.data.graph.runtime.age.AgeValues;
import io.micronaut.data.graph.runtime.operations.AbstractGraphRepositoryOperations;
import io.micronaut.data.graph.runtime.operations.GraphWriteTransaction;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Types;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

/**
 * Repository operations for a graph in PostgreSQL with Apache AGE. Each Cypher query runs through the
 * {@code cypher()} function on the JDBC connection of the current transaction, or on a connection opened for the operation.
 * Writes of entities, which run several statements, run in a transaction of their own when none is active.
 *
 * <p>The graph of an operation is that of the current tenant when there is an {@link AgeGraphTenantResolver}, else
 * the graph configured for the data source. The configured graph is created on first use, once per name, and the
 * graph of a tenant only when {@link AgeConfiguration#isCreateTenantGraphs()} allows it.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@EachBean(DataSource.class)
@Internal
final class DefaultAgeRepositoryOperations extends AbstractGraphRepositoryOperations implements AgeRepositoryOperations {

    /**
     * The session setting that records that AGE is loaded on a connection and its catalog on the search path. Its
     * value is the start time of the transaction that set it, which tells a setting the current transaction made,
     * and may still roll back, from one an earlier transaction committed.
     */
    static final String SEARCH_PATH = AgeSupport.SEARCH_PATH;

    private static final Logger LOG = LoggerFactory.getLogger(DefaultAgeRepositoryOperations.class);
    /**
     * The connection interface of the PostgreSQL driver, when it is on the classpath.
     */
    private static final @Nullable Class<?> PG_CONNECTION = ClassUtils.forName("org.postgresql.PGConnection", DefaultAgeRepositoryOperations.class.getClassLoader()).orElse(null);

    private final ConnectionOperations<Connection> connectionOperations;
    private final @Nullable TransactionOperations<Connection> transactionOperations;
    private final String defaultGraph;
    private final Set<String> configuredGraphs;
    private @Nullable AgeGraphTenantResolver tenantResolver;
    private final boolean createExtension;
    private final boolean createGraph;
    private final boolean createTenantGraphs;
    private final JsonMapper jsonMapper;
    /**
     * The physical connections AGE is loaded on, for good: the loading was committed.
     */
    private final Set<Connection> preparedConnections = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /**
     * The graphs known to exist for good: created outside a transaction, or seen committed.
     */
    private final Set<String> readyGraphs = ConcurrentHashMap.newKeySet();
    /**
     * Serializes the creations of graphs outside a transaction, so that concurrent first operations create each once.
     */
    private final Object graphLock = new Object();
    // An immutable list, replaced whole, so a volatile reference publishes it safely
    @SuppressWarnings("java:S3077")
    private volatile List<String> indexStatements = List.of();

    @SuppressWarnings("ParameterNumber")
    DefaultAgeRepositoryOperations(@Parameter ConnectionOperations<Connection> connectionOperations,
                                   @Parameter @Nullable TransactionOperations<Connection> transactionOperations,
                                   @Parameter String dataSourceName,
                                   AgeConfiguration configuration,
                                   JsonMapper jsonMapper,
                                   DateTimeProvider<Object> dateTimeProvider,
                                   RuntimeEntityRegistry runtimeEntityRegistry,
                                   DataConversionService conversionService,
                                   AttributeConverterRegistry attributeConverterRegistry,
                                   @Named("io") @Nullable ExecutorService executorService,
                                   List<GraphValueEncoderRegistrar> encoderRegistrars,
                                   GraphSerde graphSerde) {
        super(new AgeCypherQueryBuilder(), dateTimeProvider, runtimeEntityRegistry, conversionService, attributeConverterRegistry, executorService, encoderRegistrars, graphSerde);
        this.connectionOperations = connectionOperations;
        this.transactionOperations = transactionOperations;
        this.defaultGraph = AgeStatements.validateGraphName(configuration.graphFor(dataSourceName));
        this.configuredGraphs = configuration.configuredGraphs();
        this.createExtension = configuration.isCreateExtension();
        this.createGraph = configuration.isCreateGraph();
        this.createTenantGraphs = configuration.isCreateTenantGraphs();
        this.jsonMapper = jsonMapper;
    }

    /**
     * The resolver of the tenant graph, when multi-tenancy is enabled.
     *
     * @param tenantResolver The resolver
     */
    @Inject
    void setTenantResolver(@Nullable AgeGraphTenantResolver tenantResolver) {
        this.tenantResolver = tenantResolver;
    }

    /**
     * The graph of the current tenant, or the configured graph when there is no tenant. A tenant cannot use the
     * graph of any data source.
     */
    private String currentGraph() {
        String tenantGraph = tenantResolver == null ? null : tenantResolver.resolveTenantGraph();
        return tenantGraph == null ? defaultGraph : AgeStatements.validateTenantGraphName(tenantGraph, configuredGraphs);
    }

    @Override
    protected void registerEncoders(GraphValueEncoders encoders) {
        AgeParameters.registerEncoders(encoders);
    }

    /**
     * Creates the vertex label tables and indexes of entities in the configured graph, and in each tenant graph on
     * its first use.
     *
     * @param entityTypes The entity types
     */
    void createIndexes(Collection<Class<?>> entityTypes) {
        List<String> statements = buildCreateIndexStatements(entityTypes);
        if (statements.isEmpty()) {
            return;
        }
        synchronized (graphLock) {
            this.indexStatements = List.copyOf(statements);
            // A graph used before now has not had these statements run on it
            this.readyGraphs.clear();
        }
        connectionOperations.execute(ConnectionDefinition.DEFAULT, status -> {
            Connection connection = status.getConnection();
            try {
                prepare(connection, defaultGraph);
                createIndexes(connection, defaultGraph);
            } catch (SQLException e) {
                throw new DataAccessException("Error creating the indexes of graph [" + defaultGraph + "]: " + e.getMessage(), e);
            }
            return null;
        });
    }

    private void createIndexes(Connection connection, String graph) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            for (String sql : indexStatements) {
                String forGraph = AgeStatements.forGraph(sql, graph);
                if (LOG.isDebugEnabled()) {
                    LOG.debug("Creating an Apache AGE index: {}", forGraph);
                }
                statement.execute(forGraph);
            }
        }
    }

    @Override
    protected <R> R read(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        return run(annotationMetadata, work);
    }

    /**
     * Runs work that writes in the current transaction, or else in a transaction of its own: a save writes its node,
     * related nodes and relationships one statement at a time, and a batch one node at a time, so that without a
     * transaction a failing statement would leave the statements before it committed.
     */
    @Override
    protected <R> R write(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        // Resolved once, so that the queries of one operation run on one graph
        String graph = currentGraph();
        return connectionOperations.findConnectionStatus()
            .map(status -> work.apply(session(status.getConnection(), graph)))
            .orElseGet(() -> connectionOperations.execute(
                ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
                status -> inTransaction(status.getConnection(), graph, work)
            ));
    }

    private <R> R inTransaction(Connection connection, String graph, Function<GraphSession, R> work) {
        try {
            if (!connection.getAutoCommit()) {
                return work.apply(session(connection, graph));
            }
            connection.setAutoCommit(false);
            return commitOrRollback(connection, graph, work);
        } catch (SQLException e) {
            throw new DataAccessException("Error running an Apache AGE write in a transaction: " + e.getMessage(), e);
        }
    }

    @Override
    protected <R> R writeInTransaction(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        if (transactionOperations == null) {
            // Transactions of the data source are managed elsewhere, such as by JPA: the write joins the transaction of
            // the current connection, or else commits or rolls back on it, or on a connection of its own
            String graph = currentGraph();
            return connectionOperations.findConnectionStatus()
                .map(status -> inTransaction(status.getConnection(), graph, work))
                .orElseGet(() -> connectionOperations.execute(
                    ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
                    status -> inTransaction(status.getConnection(), graph, work)
                ));
        }
        // Joins the current transaction, or begins one so that the statements of the write commit or roll back together
        String graph = currentGraph();
        return transactionOperations.execute(GraphWriteTransaction.of(annotationMetadata), status -> work.apply(session(status.getConnection(), graph)));
    }

    /**
     * Runs work in a transaction that commits when the work completes and rolls back on any failure, an error
     * included: turning auto-commit back on commits what a transaction left open. A failure to turn it back on is
     * added to the failure of the work rather than hiding it.
     */
    @SuppressWarnings("java:S1181")
    <R> R commitOrRollback(Connection connection, String graph, Function<GraphSession, R> work) throws SQLException {
        R result;
        try {
            result = work.apply(session(connection, graph));
            connection.commit();
        } catch (Throwable e) {
            rollback(connection, e);
            restoreAutoCommit(connection, e);
            throw e;
        }
        connection.setAutoCommit(true);
        return result;
    }

    private static void rollback(Connection connection, Throwable cause) {
        try {
            connection.rollback();
        } catch (SQLException rollbackError) {
            cause.addSuppressed(rollbackError);
        }
    }

    private static void restoreAutoCommit(Connection connection, Throwable cause) {
        try {
            connection.setAutoCommit(true);
        } catch (SQLException autoCommitError) {
            cause.addSuppressed(autoCommitError);
        }
    }

    private <R> R run(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        // Resolved once, so that the queries of one operation run on one graph
        String graph = currentGraph();
        return connectionOperations.findConnectionStatus()
            .map(status -> work.apply(session(status.getConnection(), graph)))
            .orElseGet(() -> connectionOperations.execute(
                ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata),
                status -> work.apply(session(status.getConnection(), graph))
            ));
    }

    /**
     * A session for the statements of one operation on one connection, which prepares the connection and graph
     * before its first statement only: nothing else runs on the connection until the operation completes.
     */
    private GraphSession session(Connection connection, String graph) {
        boolean[] prepared = new boolean[1];
        return (query, parameters) -> {
            GraphResult result = run(connection, graph, query, parameters, !prepared[0]);
            prepared[0] = true;
            return result;
        };
    }

    /**
     * Runs a statement built by {@link AgeCypherQueryBuilder} when the repository was compiled, whose result columns
     * carry the names of the columns of its Cypher query.
     */
    private GraphResult run(Connection connection, String graph, String statement, Map<String, Object> parameters, boolean prepare) {
        String sql = AgeStatements.readingJson(AgeStatements.forGraph(statement, graph));
        try {
            if (prepare) {
                prepare(connection, graph);
            }
            if (LOG.isTraceEnabled()) {
                // Parameter values may hold personal data, so they are logged at TRACE only
                LOG.trace("Executing Cypher on Apache AGE: {} with parameters {}", sql, parameters);
            } else if (LOG.isDebugEnabled()) {
                LOG.debug("Executing Cypher on Apache AGE: {}", sql);
            }
            try (PreparedStatement preparedStatement = connection.prepareStatement(sql)) {
                if (AgeStatements.takesParameters(statement)) {
                    preparedStatement.setObject(1, AgeParameters.write(jsonMapper, parameters), Types.OTHER);
                }
                List<GraphRecord> records = new ArrayList<>();
                try (ResultSet resultSet = preparedStatement.executeQuery()) {
                    ResultSetMetaData metaData = resultSet.getMetaData();
                    int count = metaData.getColumnCount();
                    List<String> columns = new ArrayList<>(count);
                    for (int i = 1; i <= count; i++) {
                        columns.add(metaData.getColumnLabel(i));
                    }
                    while (resultSet.next()) {
                        List<Object> values = new ArrayList<>(count);
                        for (int i = 1; i <= count; i++) {
                            values.add(AgeValues.read(jsonMapper, resultSet.getString(i)));
                        }
                        records.add(new GraphRecord(columns, values));
                    }
                }
                return new GraphResult(records, -1);
            }
        } catch (SQLException e) {
            throw AgeSupport.mapQueryError("Error executing Cypher query on Apache AGE [" + sql + "]: " + e.getMessage(), e);
        }
    }

    @Override
    protected GraphQuery prepare(PreparedQuery<?, ?> preparedQuery, boolean applyLimits) {
        AgeSupport.checkReadable(preparedQuery);
        return super.prepare(preparedQuery, applyLimits);
    }

    @Override
    protected void appendSortAndLimit(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort, Limit limit) {
        // Sorting and limits requested at runtime belong to the Cypher query inside the statement
        AgeSupport.appendCypherSortAndLimit(query, entity, sort, limit, super::appendSortAndLimit);
    }

    /**
     * Loads AGE on the connection, once per physical connection, and on the first use of a graph creates it if
     * allowed, and the indexes of a tenant graph.
     *
     * @param connection The connection
     * @param graph      The graph of the operation
     */
    private void prepare(Connection connection, String graph) throws SQLException {
        loadAge(connection);
        if (!readyGraphs.contains(graph) && (createGraph || !graph.equals(defaultGraph))) {
            ensureGraph(connection, graph);
        }
    }

    /**
     * Loads AGE on a connection and puts its catalog on the search path, unless the session has them already:
     * a pooled connection keeps both across checkouts, and records that it does in the session setting
     * {@link AgeSupport#PREPARED_SETTING}, which a transaction that rolls back reverts along with the search path. A
     * connection is only remembered as prepared once the setting is committed, so that a connection that runs
     * several transactions, one after the other, is prepared again after one that rolled the loading back.
     *
     * <p>The {@code SCHEMA} multi-tenancy mode sets the schema of the connection for the operations of other
     * repositories of a tenant, which drops the AGE catalog from a connection that has it loaded: with a tenant
     * resolver, the catalog goes back on the path.</p>
     *
     * @param connection The connection of the operation
     */
    private void loadAge(Connection connection) throws SQLException {
        Connection physical = physicalConnection(connection);
        if (preparedConnections.contains(physical)) {
            if (tenantResolver != null) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(SEARCH_PATH);
                }
            }
            return;
        }
        boolean autoCommit = connection.getAutoCommit();
        try (Statement statement = connection.createStatement()) {
            int state = sessionState(connection, AgeSupport.PREPARED_SETTING);
            if (state == AgeSupport.COMMITTED) {
                preparedConnections.add(physical);
            }
            if (state != AgeSupport.ABSENT && tenantResolver != null) {
                statement.execute(SEARCH_PATH);
            }
            if (state == AgeSupport.ABSENT) {
                LOG.debug("Loading Apache AGE on a connection");
                if (createExtension) {
                    statement.execute(AgeSupport.CREATE_EXTENSION_SQL);
                }
                statement.execute(AgeSupport.LOAD_EXTENSION_SQL);
                statement.execute(SEARCH_PATH);
                markSession(connection, AgeSupport.PREPARED_SETTING);
                if (autoCommit) {
                    // Committed at once
                    preparedConnections.add(physical);
                }
            }
            // Otherwise set by this transaction, which may yet roll it back: checked again by the next operation
        }
    }

    /**
     * @return {@link AgeSupport#ABSENT} when the session does not have the setting,
     * {@link AgeSupport#CURRENT_TRANSACTION} when the current transaction set it, or
     * {@link AgeSupport#COMMITTED} when an earlier transaction did
     */
    private static int sessionState(Connection connection, String setting) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(AgeSupport.SESSION_STATE_JDBC_QUERY)) {
            statement.setString(1, setting);
            statement.setString(2, setting);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : AgeSupport.ABSENT;
            }
        }
    }

    /**
     * Records in a session setting that the current transaction prepared the session, which a rollback reverts.
     */
    private static void markSession(Connection connection, String setting) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(AgeSupport.MARK_SESSION_JDBC_SQL)) {
            statement.setString(1, setting);
            statement.execute();
        }
    }

    /**
     * The connection a pool proxy wraps, which outlives the proxy handed out for one checkout.
     *
     * @param connection The connection
     * @return The underlying connection, or the connection itself when it wraps none
     */
    static Connection physicalConnection(Connection connection) {
        try {
            // A pool such as DBCP answers an unwrap to Connection with its own proxy: the driver's connection is asked for
            if (PG_CONNECTION != null && connection.isWrapperFor(PG_CONNECTION)) {
                Object unwrapped = connection.unwrap(PG_CONNECTION);
                if (unwrapped instanceof Connection physical) {
                    return physical;
                }
            }
            if (connection.isWrapperFor(Connection.class)) {
                Connection unwrapped = connection.unwrap(Connection.class);
                if (unwrapped != null) {
                    return unwrapped;
                }
            }
        } catch (SQLException e) {
            LOG.debug("Cannot unwrap the connection, AGE is loaded once per checkout: {}", e.getMessage());
        }
        return connection;
    }

    /**
     * Creates the graph on the connection of the operation, so that no second connection is needed while the
     * operation holds one. Outside a transaction the graph is created at once, by one thread at a time. Inside a
     * transaction it is created with the transaction, so that a rollback undoes it and the next operation creates it
     * again; this takes no lock, as the transaction may hold on to the catalog rows of the graph until it ends. The
     * graph is ready once it exists and, for a tenant graph, its indexes do: this runs on the first use of a graph in a
     * process, as the graph may predate the indexes, and a failure leaves the graph to be tried again.
     */
    private void ensureGraph(Connection connection, String graph) throws SQLException {
        if (!connection.getAutoCommit()) {
            ensureGraphInTransaction(connection, graph);
            return;
        }
        synchronized (graphLock) {
            if (!readyGraphs.contains(graph)) {
                if (mayCreate(graph)) {
                    createGraph(connection, graph);
                } else if (!graphExists(connection, graph)) {
                    throw AgeSupport.tenantGraphAbsent(graph);
                }
                if (hasTenantIndexes(graph)) {
                    createIndexes(connection, graph);
                }
                readyGraphs.add(graph);
            }
        }
    }

    private void ensureGraphInTransaction(Connection connection, String graph) throws SQLException {
        int state = graphState(connection, graph);
        if (state == AgeSupport.ABSENT) {
            createGraphInTransaction(connection, graph);
        }
        if (hasTenantIndexes(graph)) {
            createIndexesInTransaction(connection, graph);
        } else if (state == AgeSupport.COMMITTED) {
            readyGraphs.add(graph);
        }
    }

    private void createGraphInTransaction(Connection connection, String graph) throws SQLException {
        if (!mayCreate(graph)) {
            throw AgeSupport.tenantGraphAbsent(graph);
        }
        // A savepoint keeps the transaction usable when another transaction creates the graph at the same time
        Savepoint savepoint = connection.setSavepoint();
        try (PreparedStatement create = connection.prepareStatement(AgeSupport.CREATE_GRAPH_JDBC_SQL)) {
            LOG.debug("Creating Apache AGE graph [{}]", graph);
            create.setString(1, graph);
            create.execute();
            try (PreparedStatement created = connection.prepareStatement(AgeSupport.MARK_CREATED_JDBC_SQL)) {
                created.setString(1, AgeSupport.createdSetting(graph));
                created.execute();
            }
            connection.releaseSavepoint(savepoint);
        } catch (SQLException e) {
            connection.rollback(savepoint);
            if (graphState(connection, graph) == AgeSupport.ABSENT) {
                throw e;
            }
            LOG.debug("Apache AGE graph [{}] was created by another transaction: {}", graph, e.getMessage());
        }
    }

    /**
     * Creates the indexes of a tenant graph with the current transaction, once per transaction, with a session setting
     * that a rollback reverts recording that it did. The graph is only ready once a later transaction of the session
     * sees that setting committed.
     *
     * <p>Creating an index locks its table against writes until the transaction ends, even when the index exists, so
     * two first transactions that both go on to write would deadlock: an advisory lock makes them take turns.</p>
     */
    private void createIndexesInTransaction(Connection connection, String graph) throws SQLException {
        String setting = AgeSupport.indexedSetting(graph);
        int state = sessionState(connection, setting);
        if (state == AgeSupport.COMMITTED) {
            readyGraphs.add(graph);
        }
        if (state != AgeSupport.ABSENT) {
            return;
        }
        // A savepoint keeps the transaction usable when the indexes cannot be created
        Savepoint savepoint = connection.setSavepoint();
        try (PreparedStatement lock = connection.prepareStatement(AgeSupport.ADVISORY_XACT_LOCK_JDBC_SQL)) {
            lock.setString(1, setting);
            lock.execute();
            createIndexes(connection, graph);
            markSession(connection, setting);
            connection.releaseSavepoint(savepoint);
        } catch (SQLException e) {
            connection.rollback(savepoint);
            throw e;
        }
    }

    /**
     * Whether a graph that does not exist may be created: tenant graphs have a setting of their own, as tenant ids may
     * come from requests.
     */
    private boolean mayCreate(String graph) {
        return graph.equals(defaultGraph) || createTenantGraphs;
    }

    /**
     * Whether a graph needs the indexes created at startup, which only cover the configured graph.
     */
    private boolean hasTenantIndexes(String graph) {
        return !indexStatements.isEmpty() && !graph.equals(defaultGraph);
    }

    /**
     * @return {@link AgeSupport#ABSENT} when the graph does not exist for the current transaction,
     * {@link AgeSupport#CURRENT_TRANSACTION} when the current transaction created it, or
     * {@link AgeSupport#COMMITTED} when it exists for good. The marker covers a graph created here, in a savepoint,
     * and the transaction of the catalog row one that the application created.
     */
    private static int graphState(Connection connection, String graph) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(AgeSupport.GRAPH_STATE_JDBC_QUERY)) {
            statement.setString(1, AgeSupport.createdSetting(graph));
            statement.setString(2, graph);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : AgeSupport.ABSENT;
            }
        }
    }

    /**
     * Creates a graph unless it exists. Another instance may create it between the check and the call, in which
     * case the call fails on the schema or the catalog row the other instance created: the failure is tolerated
     * when the graph exists afterwards.
     *
     * @param connection A connection in auto-commit mode
     * @param graph      The graph name, a validated identifier
     * @return Whether this call created the graph
     * @throws SQLException if the graph can neither be created nor found
     */
    static boolean createGraph(Connection connection, String graph) throws SQLException {
        if (graphExists(connection, graph)) {
            return false;
        }
        LOG.debug("Creating Apache AGE graph [{}]", graph);
        try (PreparedStatement create = connection.prepareStatement(AgeSupport.CREATE_GRAPH_JDBC_SQL)) {
            create.setString(1, graph);
            create.execute();
            return true;
        } catch (SQLException e) {
            if (!graphExists(connection, graph)) {
                throw e;
            }
            LOG.debug("Apache AGE graph [{}] was created by another instance: {}", graph, e.getMessage());
            return false;
        }
    }

    private static boolean graphExists(Connection connection, String graph) throws SQLException {
        try (PreparedStatement exists = connection.prepareStatement(AgeSupport.GRAPH_EXISTS_JDBC_SQL)) {
            exists.setString(1, graph);
            try (ResultSet resultSet = exists.executeQuery()) {
                return resultSet.next();
            }
        }
    }
}
