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
package io.micronaut.data.neo4j.operations;

import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.context.BeanLocator;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.graph.runtime.GraphResult;
import io.micronaut.data.graph.runtime.GraphSession;
import io.micronaut.data.graph.runtime.GraphValueEncoderRegistrar;
import io.micronaut.data.graph.runtime.serde.GraphSerde;
import io.micronaut.data.graph.runtime.operations.AbstractGraphRepositoryOperations;
import io.micronaut.data.graph.runtime.operations.GraphWriteTransaction;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.neo4j.session.Neo4jDriverRegistration;
import io.micronaut.data.neo4j.session.Neo4jConnection;
import io.micronaut.data.neo4j.session.Neo4jConnectionOperations;
import io.micronaut.data.neo4j.session.Neo4jSessionConfigurer;
import io.micronaut.data.neo4j.transaction.Neo4jTransactionOperations;
import io.micronaut.data.operations.async.AsyncRepositoryOperations;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.operations.ReactorToAsyncOperationsAdaptor;
import io.micronaut.data.runtime.operations.internal.SynchronizedLazyValue;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;
import org.neo4j.driver.Record;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.exceptions.Neo4jException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

/**
 * Repository operations backed by the Neo4j Java driver. Queries run in the transaction of the current connection,
 * or as auto-commit queries in a session opened for the operation. Writes of entities, which run several statements,
 * run in a transaction of their own when none is active.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@EachBean(Neo4jDriverRegistration.class)
@Internal
final class DefaultNeo4jRepositoryOperations extends AbstractGraphRepositoryOperations implements Neo4jRepositoryOperations {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultNeo4jRepositoryOperations.class);

    private final Neo4jConnectionOperations connectionOperations;
    private final Neo4jTransactionOperations transactionOperations;
    private final BeanLocator beanLocator;
    private final String driverName;
    private final Driver driver;
    private final Neo4jSessionConfigurer sessions;
    private final SynchronizedLazyValue<Neo4jReactorRepositoryOperations> reactiveOperations = new SynchronizedLazyValue<>();
    private final SynchronizedLazyValue<ReactorToAsyncOperationsAdaptor> asyncOperations = new SynchronizedLazyValue<>();

    DefaultNeo4jRepositoryOperations(@Parameter Neo4jDriverRegistration registration,
                                     @Parameter Neo4jConnectionOperations connectionOperations,
                                     @Parameter Neo4jTransactionOperations transactionOperations,
                                     @Parameter Neo4jSessionConfigurer sessions,
                                     BeanLocator beanLocator,
                                     DateTimeProvider<Object> dateTimeProvider,
                                     RuntimeEntityRegistry runtimeEntityRegistry,
                                     DataConversionService conversionService,
                                     AttributeConverterRegistry attributeConverterRegistry,
                                     @Named("io") @Nullable ExecutorService executorService,
                                     List<GraphValueEncoderRegistrar> encoderRegistrars,
                                     GraphSerde graphSerde) {
        super(new CypherQueryBuilder(), dateTimeProvider, runtimeEntityRegistry, conversionService, attributeConverterRegistry, executorService, encoderRegistrars, graphSerde);
        this.connectionOperations = connectionOperations;
        this.transactionOperations = transactionOperations;
        this.beanLocator = beanLocator;
        this.driverName = registration.name();
        this.driver = registration.driver();
        this.sessions = sessions;
    }

    @Override
    public Neo4jReactorRepositoryOperations reactive() {
        return reactiveOperations.get(() -> beanLocator.getBean(Neo4jReactorRepositoryOperations.class, Qualifiers.byName(driverName)));
    }

    @Override
    public AsyncRepositoryOperations async() {
        // On the reactive driver, so that a transaction of an asynchronous method covers both kinds of repository
        return asyncOperations.get(() -> new ReactorToAsyncOperationsAdaptor(reactive(), executor()));
    }

    /**
     * Creates the indexes and unique constraints of entities in the configured database of the driver, each in its
     * own auto-committed statement since Neo4j does not change the schema and the data in one transaction. The
     * session is opened without consulting the tenant resolver, as there is no tenant at startup.
     *
     * @param entityTypes The entity types
     */
    void createIndexes(Collection<Class<?>> entityTypes) {
        List<String> statements = buildCreateIndexStatements(entityTypes);
        if (statements.isEmpty()) {
            return;
        }
        try (Session session = driver.session(sessions.configuredDatabaseSessionConfig())) {
            Neo4jConnection connection = new Neo4jConnection(session);
            for (String statement : statements) {
                run(connection, statement, Map.of());
            }
        }
    }

    @Override
    protected <R> R read(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        // A session opened for a read alone is read-only, so that a cluster routes it to a reader
        return run(ConnectionDefinition.READ_ONLY, annotationMetadata, work);
    }

    @Override
    protected <R> R write(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        return run(ConnectionDefinition.DEFAULT, annotationMetadata, work);
    }

    @Override
    protected <R> R writeInTransaction(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        // Joins the current transaction, or begins one so that the statements of the write commit or roll back together
        return transactionOperations.execute(GraphWriteTransaction.of(annotationMetadata), status -> work.apply(session(status.getConnection())));
    }

    private <R> R run(ConnectionDefinition definition, AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        return connectionOperations.execute(
            definition.withAnnotationMetadata(annotationMetadata),
            status -> work.apply(session(status.getConnection()))
        );
    }

    private static GraphSession session(Neo4jConnection connection) {
        return (query, parameters) -> run(connection, query, parameters);
    }

    private static GraphResult run(Neo4jConnection connection, String query, Map<String, Object> parameters) {
        Neo4jQuerySupport.log(LOG, false, query, parameters);
        try {
            Result result = connection.getQueryRunner().run(query, parameters);
            List<Record> records = result.list();
            List<GraphRecord> decoded = new ArrayList<>(records.size());
            for (Record record : records) {
                decoded.add(Neo4jValues.decode(record));
            }
            long updateCount = Neo4jValues.updateCount(result.consume().counters());
            return new GraphResult(decoded, updateCount);
        } catch (Neo4jException e) {
            throw Neo4jQuerySupport.error(query, e);
        }
    }
}
