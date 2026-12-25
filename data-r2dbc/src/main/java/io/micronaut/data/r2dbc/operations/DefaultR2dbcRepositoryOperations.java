/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.r2dbc.operations;

import io.micronaut.aop.InvocationContext;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.runtime.convert.DatabaseType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.reactive.ReactorConnectionOperations;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.DataIntegrityViolationException;
import io.micronaut.data.exceptions.EntityExistsException;
import io.micronaut.data.exceptions.NonUniqueResultException;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.JoinPath;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.vector.search.SearchResults;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;
import io.micronaut.data.model.runtime.EntityOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedDataOperation;
import io.micronaut.data.annotation.Fetch;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.QueryOutParameterBinding;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.StoredQuery.OperationType;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import io.micronaut.data.operations.async.AsyncRepositoryOperations;
import io.micronaut.data.operations.DeleteReturningRepositoryOperations;
import io.micronaut.data.operations.reactive.BlockingExecutorReactorRepositoryOperations;
import io.micronaut.data.r2dbc.annotation.R2dbcRepository;
import io.micronaut.data.r2dbc.config.DataR2dbcConfiguration;
import io.micronaut.data.r2dbc.connection.R2dbcConnectionState;
import io.micronaut.data.r2dbc.convert.R2dbcConversionContext;
import io.micronaut.data.r2dbc.exceptions.R2dbcExceptionUtils;
import io.micronaut.data.r2dbc.mapper.ColumnIndexR2dbcResultReader;
import io.micronaut.data.r2dbc.mapper.ColumnNameByIndexR2dbcResultReader;
import io.micronaut.data.r2dbc.mapper.ColumnNameExistenceAwareReadableR2dbcResultReader;
import io.micronaut.data.r2dbc.mapper.ColumnNameExistenceAwareR2dbcResultSetReader;
import io.micronaut.data.r2dbc.mapper.ColumnNameR2dbcResultReader;
import io.micronaut.data.r2dbc.mapper.ReadableTupleMapper;
import io.micronaut.data.r2dbc.mapper.R2dbcQueryStatement;
import io.micronaut.data.r2dbc.mapper.RowTupleMapper;
import io.micronaut.data.r2dbc.transaction.R2dbcReactorTransactionOperations;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.convert.RuntimePersistentPropertyConversionContext;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.mapper.ResultReader;
import io.micronaut.data.runtime.mapper.sql.SqlJsonColumnReader;
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper;
import io.micronaut.data.runtime.mapper.sql.SqlTypeMapper;
import io.micronaut.data.runtime.mapper.sql.SearchResultsMapper;
import io.micronaut.data.runtime.multitenancy.SchemaTenantResolver;
import io.micronaut.data.runtime.operations.ReactorToAsyncOperationsAdaptor;
import io.micronaut.data.runtime.operations.internal.AbstractReactiveEntitiesOperations;
import io.micronaut.data.runtime.operations.internal.AbstractReactiveEntityOperations;
import io.micronaut.data.runtime.operations.internal.ExecutorServiceResolver;
import io.micronaut.data.runtime.operations.internal.OperationContext;
import io.micronaut.data.runtime.operations.internal.ReactiveCascadeOperations;
import io.micronaut.data.runtime.operations.internal.SynchronizedLazyValue;
import io.micronaut.data.runtime.operations.internal.query.BindableParametersStoredQuery;
import io.micronaut.data.runtime.operations.internal.sql.AbstractSqlRepositoryOperations;
import io.micronaut.data.runtime.operations.internal.sql.DefaultSqlPreparedQuery;
import io.micronaut.data.runtime.operations.internal.sql.OracleReturningMetadata;
import io.micronaut.data.runtime.operations.internal.sql.OracleReturningRowCount;
import io.micronaut.data.runtime.operations.internal.sql.SqlJsonColumnMapperProvider;
import io.micronaut.data.runtime.operations.internal.sql.SqlPreparedQuery;
import io.micronaut.data.runtime.operations.internal.sql.SqlStoredQuery;
import io.micronaut.data.runtime.support.AbstractConversionContext;
import io.micronaut.json.JsonMapper;
import io.micronaut.transaction.exceptions.TransactionSystemException;
import io.micronaut.transaction.reactive.ReactiveTransactionOperations.TransactionalCallback;
import io.micronaut.transaction.reactive.ReactiveTransactionStatus;
import io.r2dbc.spi.Connection;
import io.r2dbc.spi.ConnectionFactory;
import io.r2dbc.spi.Parameters;
import io.r2dbc.spi.R2dbcException;
import io.r2dbc.spi.R2dbcType;
import io.r2dbc.spi.Readable;
import io.r2dbc.spi.Result;
import io.r2dbc.spi.Row;
import io.r2dbc.spi.Statement;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Named;
import jakarta.persistence.Tuple;
import org.reactivestreams.Publisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Defines an implementation of Micronaut Data's core interfaces for R2DBC.
 *
 * @author graemerocher
 * @author Denis Stepanov
 * @since 1.0.0
 */
@EachBean(ConnectionFactory.class)
@Internal
final class DefaultR2dbcRepositoryOperations extends AbstractSqlRepositoryOperations<Row, Statement, RuntimeException>
    implements BlockingExecutorReactorRepositoryOperations, R2dbcRepositoryOperations, R2dbcOperations, DeleteReturningRepositoryOperations,
    ReactiveCascadeOperations.ReactiveCascadeOperationsHelper<DefaultR2dbcRepositoryOperations.R2dbcOperationContext> {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultR2dbcRepositoryOperations.class);

    private final ConnectionFactory connectionFactory;
    private final DefaultR2dbcReactiveRepositoryOperations reactiveOperations;
    private final ExecutorServiceResolver executorServiceResolver;
    private final SynchronizedLazyValue<AsyncRepositoryOperations> asyncRepositoryOperations = new SynchronizedLazyValue<>();
    private final ReactiveCascadeOperations<R2dbcOperationContext> cascadeOperations;
    private final R2dbcReactorTransactionOperations transactionOperations;
    private final ReactorConnectionOperations<Connection> connectionOperations;
    @Nullable
    private final SchemaTenantResolver schemaTenantResolver;
    private final R2dbcSchemaHandler schemaHandler;
    private final DataR2dbcConfiguration configuration;
    private final Map<Dialect, VectorBindSupport> vectorBindSupportByDialect = new EnumMap<>(Dialect.class);
    private final Map<Dialect, List<R2dbcExceptionMapper>> r2dbcExceptionMappers = new EnumMap<>(Dialect.class);
    private final Map<Dialect, R2dbcUpsertReturningExecutor> upsertReturningExecutors = new EnumMap<>(Dialect.class);
    private final Integer defaultFetchSize;

    /**
     * Default constructor.
     *
     * @param dataSourceName              The data source name
     * @param connectionFactory           The associated connection factory
     * @param dateTimeProvider            The date time provider
     * @param runtimeEntityRegistry       The runtime entity registry
     * @param applicationContext          The bean context
     * @param executorService             The executor
     * @param conversionService           The conversion service
     * @param attributeConverterRegistry  The attribute converter registry
     * @param schemaTenantResolver        The schema tenant resolver
     * @param schemaHandler               The schema handler
     * @param configuration               The configuration
     * @param jsonMapper                  The JSON mapper
     * @param sqlJsonColumnMapperProvider The SQL JSON column mapper provider
     * @param r2dbcExceptionMapperList    The R2dbc exception mapper list
     * @param upsertReturningExecutorList The dialect-specific upsert returning executors
     * @param transactionOperations       The transaction operations
     * @param connectionOperations        The connection operations
     * @param conversionContextFactory    The conversion context factory
     */
    @Internal
    @SuppressWarnings("ParameterNumber")
    DefaultR2dbcRepositoryOperations(
        @Parameter String dataSourceName,
        ConnectionFactory connectionFactory,
        @NonNull DateTimeProvider<Object> dateTimeProvider,
        RuntimeEntityRegistry runtimeEntityRegistry,
        ApplicationContext applicationContext,
        @Nullable @Named("io") ExecutorService executorService,
        DataConversionService conversionService,
        AttributeConverterRegistry attributeConverterRegistry,
        @Nullable SchemaTenantResolver schemaTenantResolver,
        R2dbcSchemaHandler schemaHandler,
        @Parameter DataR2dbcConfiguration configuration,
        @Nullable JsonMapper jsonMapper,
        SqlJsonColumnMapperProvider<Row> sqlJsonColumnMapperProvider,
        List<R2dbcExceptionMapper> r2dbcExceptionMapperList,
        List<VectorBindSupport> vectorBindSupports,
        List<R2dbcUpsertReturningExecutor> upsertReturningExecutorList,
        @Parameter R2dbcReactorTransactionOperations transactionOperations,
        @Parameter ReactorConnectionOperations<Connection> connectionOperations,
        @Parameter R2dbcDatabaseConversionContextFactory conversionContextFactory) {
        super(
            dataSourceName,
            new ColumnNameR2dbcResultReader(conversionService),
            new ColumnIndexR2dbcResultReader(conversionService),
            new R2dbcQueryStatement(conversionService),
            dateTimeProvider,
            runtimeEntityRegistry,
            applicationContext,
            conversionService,
            attributeConverterRegistry,
            jsonMapper,
            sqlJsonColumnMapperProvider,
            conversionContextFactory);
        this.connectionFactory = connectionFactory;
        this.executorServiceResolver = new ExecutorServiceResolver(executorService);
        this.schemaTenantResolver = schemaTenantResolver;
        this.schemaHandler = schemaHandler;
        this.configuration = configuration;
        this.transactionOperations = transactionOperations;
        this.connectionOperations = connectionOperations;
        this.reactiveOperations = new DefaultR2dbcReactiveRepositoryOperations();
        this.cascadeOperations = new ReactiveCascadeOperations<>(conversionService, this);
        for (R2dbcUpsertReturningExecutor executor : upsertReturningExecutorList) {
            upsertReturningExecutors.put(executor.getDialect(), executor);
        }
        if (CollectionUtils.isNotEmpty(vectorBindSupports)) {
            for (VectorBindSupport vectorBindSupport : vectorBindSupports) {
                vectorBindSupportByDialect.put(vectorBindSupport.getDialect(), vectorBindSupport);
            }
        }
        if (CollectionUtils.isNotEmpty(r2dbcExceptionMapperList)) {
            for (R2dbcExceptionMapper r2dbcExceptionMapper : r2dbcExceptionMapperList) {
                Dialect dialect = r2dbcExceptionMapper.getDialect();
                List<R2dbcExceptionMapper> dialectR2dbcExceptionMapperList = r2dbcExceptionMappers.get(dialect);
                if (dialectR2dbcExceptionMapperList == null) {
                    dialectR2dbcExceptionMapperList = new ArrayList<>();
                }
                dialectR2dbcExceptionMapperList.add(r2dbcExceptionMapper);
                r2dbcExceptionMappers.put(dialect, dialectR2dbcExceptionMapperList);
            }
        }

        this.defaultFetchSize = configuration.getDefaultFetchSize();
    }

    @Override
    protected ResultReader<Row, String> createColumnNameResultSetReaderWithColumnExistenceAware() {
        return new ColumnNameExistenceAwareR2dbcResultSetReader(columnNameResultSetReader);
    }

    @Override
    protected SqlTypeMapper<Row, Tuple> createTupleMapper() {
        return new RowTupleMapper(conversionService);
    }

    @Override
    protected Integer getFirstResultSetIndex() {
        return 0;
    }

    @Override
    public @NullUnmarked <T> T block(Function<io.micronaut.data.operations.reactive.ReactorReactiveRepositoryOperations, Mono<T>> supplier) {
        PropagatedContext propagatedContext = PropagatedContext.getOrEmpty();
        return Mono.defer(() -> supplier.apply(reactive())
                .contextWrite(ReactorPropagation.addPropagatedContext(Context.empty(), propagatedContext)))
            .block();
    }

    @Override
    public <T> Optional<T> blockOptional(Function<io.micronaut.data.operations.reactive.ReactorReactiveRepositoryOperations, Mono<T>> supplier) {
        PropagatedContext propagatedContext = PropagatedContext.getOrEmpty();
        return Mono.defer(() -> supplier.apply(reactive())
                .contextWrite(ReactorPropagation.addPropagatedContext(Context.empty(), propagatedContext)))
            .blockOptional();
    }

    @Override
    public <E, R> R deleteReturning(DeleteReturningOperation<E, R> operation) {
        return block(reactive -> reactiveOperations.deleteReturning(operation));
    }

    @Override
    public <E, R> List<R> deleteAllReturning(DeleteReturningBatchOperation<E, R> operation) {
        return block(reactive -> reactiveOperations.deleteAllReturning(operation).collectList());
    }

    @Override
    public <T> Mono<T> persistOne(R2dbcOperationContext ctx, T value, RuntimePersistentEntity<T> persistentEntity) {
        SqlStoredQuery<T, ?> storedQuery = resolveEntityInsert(ctx.annotationMetadata, ctx.repositoryType, (Class<T>) value.getClass(), persistentEntity);
        R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, storedQuery, persistentEntity, value, true);
        op.persist();
        return op.getEntity();
    }

    @Override
    public <T> Flux<T> persistBatch(R2dbcOperationContext ctx, Iterable<T> values, RuntimePersistentEntity<T> persistentEntity, Predicate<T> predicate) {
        SqlStoredQuery<T, ?> storedQuery = resolveEntityInsert(
            ctx.annotationMetadata,
            ctx.repositoryType,
            persistentEntity.getIntrospection().getBeanType(),
            persistentEntity
        );
        R2dbcEntitiesOperations<T> op = new R2dbcEntitiesOperations<>(ctx, storedQuery, persistentEntity, values, true);
        if (predicate != null) {
            op.veto(predicate);
        }
        op.persist();
        return op.getEntities();
    }

    @Override
    public <T> Mono<T> updateOne(R2dbcOperationContext ctx, T value, RuntimePersistentEntity<T> persistentEntity) {
        SqlStoredQuery<T, ?> storedQuery = resolveEntityUpdate(ctx.annotationMetadata, ctx.repositoryType, (Class<T>) value.getClass(), persistentEntity);
        R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, persistentEntity, value, storedQuery);
        op.update();
        return op.getEntity();
    }

    @Override
    public Mono<Void> persistManyAssociation(R2dbcOperationContext ctx,
                                             RuntimeAssociation runtimeAssociation,
                                             Object value, RuntimePersistentEntity<Object> persistentEntity,
                                             Object child, RuntimePersistentEntity<Object> childPersistentEntity) {
        SqlStoredQuery<Object, ?> storedQuery = resolveSqlInsertAssociation(ctx.repositoryType, runtimeAssociation, persistentEntity, value);
        R2dbcEntityOperations<Object> assocEntityOp = new R2dbcEntityOperations<>(ctx, childPersistentEntity, child, storedQuery);
        try {
            assocEntityOp.execute();
        } catch (Exception e1) {
            throw new DataAccessException("SQL error executing INSERT: " + e1.getMessage(), e1);
        }
        return assocEntityOp.getEntity().then();
    }

    @Override
    public Mono<Void> persistManyAssociationBatch(R2dbcOperationContext ctx,
                                                  RuntimeAssociation runtimeAssociation,
                                                  Object value, RuntimePersistentEntity<Object> persistentEntity,
                                                  Iterable<Object> child, RuntimePersistentEntity<Object> childPersistentEntity,
                                                  Predicate<Object> veto) {
        SqlStoredQuery<Object, ?> storedQuery = resolveSqlInsertAssociation(ctx.repositoryType, runtimeAssociation, persistentEntity, value);
        R2dbcEntitiesOperations<Object> assocEntitiesOp = new R2dbcEntitiesOperations<>(ctx, childPersistentEntity, child, storedQuery);
        assocEntitiesOp.veto(veto);
        try {
            assocEntitiesOp.execute();
        } catch (Exception e1) {
            throw new DataAccessException("SQL error executing INSERT: " + e1.getMessage(), e1);
        }
        return assocEntitiesOp.getEntities().then();
    }

    private <T> Flux<T> concatMono(Stream<Mono<T>> stream) {
        return Flux.concat(stream.toList());
    }

    @NonNull
    @Override
    public ReactorReactiveRepositoryOperations reactive() {
        return reactiveOperations;
    }

    @NonNull
    @Override
    public AsyncRepositoryOperations async() {
        return asyncRepositoryOperations.get(() -> new ReactorToAsyncOperationsAdaptor(
            reactiveOperations,
            executorServiceResolver.get()
        ));
    }

    @PreDestroy
    public void close() {
        executorServiceResolver.close();
    }

    @NonNull
    @Override
    public ConnectionFactory connectionFactory() {
        return connectionFactory;
    }

    @NonNull
    @Override
    public <T> Flux<T> withConnection(@NonNull Function<Connection, Publisher<? extends T>> handler) {
        Objects.requireNonNull(handler, "Handler cannot be null");
        if (LOG.isDebugEnabled()) {
            LOG.debug("Creating a new Connection for DataSource: " + dataSourceName);
        }
        // One resource scope: whether the work completes, fails or is cancelled, the connection is switched back to its schema
        // and its state is restored before it is closed (returned to the pool), one after the other
        return Flux.usingWhen(
            Mono.<Connection>from(connectionFactory.create()).map(connection ->
                new StatefulConnection(connection, R2dbcConnectionState.capture(connection), new AtomicReference<>())),
            statefulConnection -> tenantAware(statefulConnection, handler),
            this::release,
            (statefulConnection, throwable) -> release(statefulConnection),
            this::release);
    }

    /**
     * Runs the work on the connection, switched to the schema of the current tenant if there is one. The schema setting of
     * the connection is read before the switch, and recorded as it is read, so that the connection is switched back
     * however the work ends, also when it is cancelled during the switch.
     *
     * @param statefulConnection The connection
     * @param handler            The work
     * @param <K>                The result type
     * @return The publisher
     */
    private <K> Publisher<? extends K> tenantAware(StatefulConnection statefulConnection, Function<Connection, Publisher<? extends K>> handler) {
        Connection connection = statefulConnection.connection();
        String schemaName = schemaTenantResolver == null ? null : schemaTenantResolver.resolveTenantSchemaName();
        if (schemaName == null) {
            return handler.apply(connection);
        }
        Dialect dialect = configuration.getDialect();
        return Mono.defer(() -> Mono.from(schemaHandler.readSchemaSetting(connection, dialect)))
            .doOnNext(statefulConnection.schemaSetting()::set)
            .then(Mono.defer(() -> Mono.fromDirect(schemaHandler.useSchema(connection, dialect, schemaName))))
            .thenMany(Flux.defer(() -> handler.apply(connection)));
    }

    /**
     * Restores the state of the connection, which ends a transaction left open, switches the connection back to its
     * schema outside a transaction, and closes it (returns it to the pool), also when the switch back fails.
     *
     * @param statefulConnection The connection
     * @return The publisher
     */
    private Mono<Void> release(StatefulConnection statefulConnection) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Closing Connection for DataSource: " + dataSourceName);
        }
        Connection connection = statefulConnection.connection();
        Mono<Void> close = Mono.defer(() -> Mono.from(connection.close()));
        return statefulConnection.state().restore(connection, LOG)
            .then(Mono.defer(() -> {
                String schemaSetting = statefulConnection.schemaSetting().get();
                return schemaSetting == null
                    ? Mono.<Void>empty()
                    : R2dbcConnectionState.outsideTransaction(connection,
                        () -> schemaHandler.restoreSchemaSetting(connection, configuration.getDialect(), schemaSetting));
            }))
            .onErrorResume(e -> close.then(Mono.error(e)))
            .then(close);
    }

    @NonNull
    @Override
    public <T> Publisher<T> withTransaction(@NonNull ReactiveTransactionStatus<Connection> status,
                                            @NonNull TransactionalCallback<Connection, T> handler) {
        return transactionOperations.withTransaction(status, handler);
    }

    @Override
    public <T> Publisher<T> withTransaction(TransactionalCallback<Connection, T> handler) {
        return transactionOperations.withTransaction(handler);
    }

    private static <R> Mono<R> toSingleResult(Flux<R> flux) {
        // Prevent canceling an active stream when converting to Mono by reading full flux and returning the first result
        return Mono.fromDirect(flux.collectList().flatMap(result -> {
            if (result.isEmpty()) {
                return Mono.empty();
            }
            if (result.size() > 1) {
                return Mono.error(new NonUniqueResultException());
            }
            return Mono.just(result.get(0));
        }));
    }

    @Override
    public boolean isSupportsBatchInsert(R2dbcOperationContext context, RuntimePersistentEntity<?> persistentEntity) {
        return isSupportsBatchInsert(persistentEntity, context.dialect);
    }

    /**
     * Maps R2dbc exception, used in context of update but could be used elsewhere.
     * It will return custom {@DataAccessException} based on the {@link R2dbcException} or null
     * if it cannot be mapped to the custom {@link DataAccessException}.
     *
     * @param r2dbcException the R2dbc exception
     * @param dialect the SQL dialect
     * @return custom {@link DataAccessException} exception based on {@link R2dbcException} that was thrown or null
     * if exception is not mappable to {@link DataAccessException} in given dialect {@link R2dbcExceptionMapper}
     */
    @Nullable
    private DataAccessException mapR2dbcException(R2dbcException r2dbcException, Dialect dialect) {
        List<R2dbcExceptionMapper> dialectR2dbcExceptionMapperList = r2dbcExceptionMappers.getOrDefault(dialect, List.of());
        if (CollectionUtils.isNotEmpty(dialectR2dbcExceptionMapperList)) {
            for (R2dbcExceptionMapper dialectR2dbcExceptionMapper : dialectR2dbcExceptionMapperList) {
                DataAccessException dataAccessException = dialectR2dbcExceptionMapper.mapR2dbcException(r2dbcException);
                if (dataAccessException != null) {
                    return dataAccessException;
                }
            }
        }
        if (R2dbcExceptionUtils.isUniqueConstraintViolation(r2dbcException)) {
            return new EntityExistsException("Entity already exists: " + r2dbcException.getMessage(), r2dbcException);
        }
        if (R2dbcExceptionUtils.isIntegrityConstraintViolation(r2dbcException)) {
            return new DataIntegrityViolationException("Data integrity violation: " + r2dbcException.getMessage(), r2dbcException);
        }
        return null;
    }

    private static <T> Flux<T> executeAndMapEachRow(Statement statement, Function<Row, T> mapper) {
        return Flux.from(statement.execute())
            .flatMap(result -> Flux.from(result.map((row, rowMetadata) -> mapper.apply(row))));
    }

    /**
     * Like {@link #executeAndMapEachRow(Statement, Function)}, but reads the rows of each {@link Result} only after
     * the rows of the previous one, so the rows keep the order of the bindings of a batched statement even when the
     * rows of an earlier result arrive later.
     */
    private static <T> Flux<T> executeAndMapEachRowInResultOrder(Statement statement, Function<Row, T> mapper) {
        return Flux.from(statement.execute())
            .concatMap(result -> Flux.from(result.map((row, rowMetadata) -> mapper.apply(row))));
    }

    private static <T> Flux<T> executeAndMapEachReadable(Statement statement, Function<Readable, T> mapper) {
        return Flux.from(statement.execute())
            .flatMap(result -> Flux.from(result.map(mapper)));
    }

    private static <T> Flux<T> executeAndMapEachRowNullable(Statement statement, Function<Row, T> mapper) {
        return Flux.from(statement.execute())
            .flatMap(result -> Flux.from(result.map((row, metadata) -> Mono.justOrEmpty(mapper.apply(row)))).flatMap(t -> t));
    }

    @Override
    protected void setStatementParameter(Statement preparedStatement,
                                         int index,
                                         DataType dataType,
                                         @Nullable JsonDataType jsonDataType,
                                         @Nullable Object value,
        SqlStoredQuery<?, ?> storedQuery) {
        VectorBindSupport vectorBindSupport = vectorBindSupportByDialect.get(storedQuery.getDialect());
        if (vectorBindSupport != null && isVectorBindingCandidate(value)) {
            io.r2dbc.spi.Parameter vectorParameter = vectorBindSupport.toTypedVectorParameter(value, storedQuery.getQuery());
            if (vectorParameter != null) {
                preparedStatementWriter.setValue(preparedStatement, index, vectorParameter);
                return;
            }
        }
        super.setStatementParameter(preparedStatement, index, dataType, jsonDataType, value, storedQuery);
    }

    static boolean isVectorBindingCandidate(@Nullable Object value) {
        return value instanceof Vector;
    }

    private <T> Flux<T> executeAndMapEachReadable(Statement statement, Dialect dialect, Function<Readable, T> mapper) {
        return executeAndMapEachReadable(statement, mapper).onErrorResume(errorHandler(dialect));
    }

    private Mono<Number> executeAndGetRowsUpdatedSingle(Statement statement, Dialect dialect) {
        return executeAndGetRowsUpdated(statement)
            .onErrorResume(errorHandler(dialect))
            .as(DefaultR2dbcRepositoryOperations::toSingleResult);
    }

    private static Flux<Number> executeAndGetRowsUpdated(Statement statement) {
        return Flux.from(statement.execute())
            .flatMap(Result::getRowsUpdated)
            .map((Number n) -> n.longValue());
    }

    private <T> Function<? super Throwable, ? extends Publisher<? extends T>> errorHandler(Dialect dialect) {
        return throwable -> {
            if (throwable instanceof R2dbcException r2dbcException) {
                DataAccessException dataAccessException = mapR2dbcException(r2dbcException, dialect);
                if (dataAccessException != null) {
                    return Mono.error(dataAccessException);
                }
            }
            return Mono.error(throwable);
        };
    }

    private OracleReturningMetadata getOracleReturningMetadata(SqlStoredQuery<?, ?> storedQuery) {
        List<QueryOutParameterBinding> outParameterBindings = storedQuery.getOutParameterBindings();
        List<String> columnNames = new ArrayList<>(outParameterBindings.size());
        for (QueryOutParameterBinding outParameterBinding : outParameterBindings) {
            columnNames.add(outParameterBinding.name());
        }
        return OracleReturningMetadata.create(columnNames);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private <R> Flux<R> executeOracleReturningPreparedQuery(Statement statement, SqlPreparedQuery<?, R> preparedQuery, int startIndex) {
        Statement oracleStatement = OracleR2dbcReturningSupport.bindOracleReturningOutParameters(statement, preparedQuery, startIndex);
        SqlTypeMapper<Readable, R> mapper = createOracleReturningMapper(preparedQuery);
        return executeAndMapOracleReturningSingleNullable(oracleStatement, preparedQuery.getDialect(), readable -> mapper.map(readable, preparedQuery.getResultType()))
            .flux()
            .onErrorResume(errorHandler(preparedQuery.getDialect()));
    }

    private boolean isOracleReturningQuery(SqlStoredQuery<?, ?> storedQuery) {
        OperationType operationType = storedQuery.getOperationType();
        return storedQuery.getDialect() == Dialect.ORACLE
            && (operationType == OperationType.INSERT_RETURNING
            || operationType == OperationType.UPDATE_RETURNING
            || operationType == OperationType.DELETE_RETURNING);
    }

    private boolean isUpsertOperation(SqlStoredQuery<?, ?> storedQuery) {
        return storedQuery.getOperationType() == OperationType.UPSERT;
    }

    private boolean isUpsertReturningOperation(SqlStoredQuery<?, ?> storedQuery) {
        return isUpsertOperation(storedQuery)
            && CollectionUtils.isNotEmpty(storedQuery.getOutParameterBindings());
    }

    private boolean shouldReadGeneratedId(SqlStoredQuery<?, ?> storedQuery, boolean hasGeneratedId) {
        return hasGeneratedId
            && (!isUpsertOperation(storedQuery)
            || storedQuery.getAnnotationMetadata().isTrue(DataMethod.NAME, DataMethod.META_MEMBER_READ_GENERATED_ID));
    }

    private <T> int bindUpsertParameters(R2dbcOperationContext ctx,
                                         Statement statement,
                                         SqlStoredQuery<T, ?> storedQuery,
                                         T entity,
                                         @Nullable Map<QueryParameterBinding, Object> previousValues) {
        R2dbcParameterBinder binder = new R2dbcParameterBinder(ctx, statement, storedQuery);
        storedQuery.bindParameters(binder, ctx.invocationContext, entity, previousValues);
        return binder.currentIndex();
    }

    @SuppressWarnings("unchecked")
    private <T> SqlStoredQuery<T, ?> prepareStoredQuery(SqlStoredQuery<T, ?> storedQuery, T entity) {
        if (storedQuery instanceof SqlPreparedQuery<T, ?> sqlPreparedQuery) {
            SqlStoredQuery<T, Object> typedStoredQuery = (SqlStoredQuery<T, Object>) storedQuery;
            SqlPreparedQuery<T, Object> typedPreparedQuery = (SqlPreparedQuery<T, Object>) sqlPreparedQuery;
            DefaultSqlPreparedQuery<T, Object> entityPreparedQuery = new DefaultSqlPreparedQuery<>(typedPreparedQuery, typedStoredQuery);
            entityPreparedQuery.prepare(entity);
            return entityPreparedQuery;
        }
        return storedQuery;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private <E, R> SqlTypeMapper<Readable, R> createOracleReturningMapper(SqlStoredQuery<E, R> storedQuery) {
        OracleReturningMetadata metadata = getOracleReturningMetadata(storedQuery);
        ColumnNameByIndexR2dbcResultReader resultReader = new ColumnNameByIndexR2dbcResultReader(conversionService, metadata.columnIndexesByName());
        SqlJsonColumnReader<Readable> reader = jsonMapper != null ? () -> jsonMapper : null;
        if (storedQuery.getResultType().equals(Tuple.class)) {
            return (SqlTypeMapper<Readable, R>) new ReadableTupleMapper(
                conversionService,
                metadata.canonicalColumnIndexesByName()
            );
        }
        if (storedQuery.getResultType().equals(Object[].class)) {
            SqlTypeMapper<Readable, Tuple> tupleMapper = new ReadableTupleMapper(
                conversionService,
                metadata.canonicalColumnIndexesByName()
            );
            return new SqlTypeMapper<>() {
                @Override
                public boolean hasNext(Readable resultSet) {
                    throw new IllegalStateException("Not supported!");
                }

                @Override
                public @Nullable R map(Readable object, Class<R> type) throws DataAccessException {
                    Tuple tuple = tupleMapper.map(object, Tuple.class);
                    return tuple == null ? null : (R) tuple.toArray();
                }

                @Override
                public @Nullable Object read(Readable object, String name) {
                    return tupleMapper.read(object, name);
                }
            };
        }
        RuntimePersistentEntity<E> persistentEntity = storedQuery.getPersistentEntity();
        if (storedQuery.getResultDataType() == DataType.ENTITY) {
            return new SqlResultEntityTypeMapper<>(
                getEntity(storedQuery.getResultType()),
                resultReader,
                Set.of(),
                reader,
                conversionService
            );
        }
        if (isDtoProjection(storedQuery)) {
            RuntimePersistentEntity<R> resultPersistentEntity = getEntity(storedQuery.getResultType());
            RuntimePersistentEntity<R> dtoPersistentEntity = resolveDtoPersistentEntity(
                storedQuery.getAnnotationMetadata(),
                persistentEntity,
                resultPersistentEntity
            );
            return new SqlResultEntityTypeMapper<>(
                dtoPersistentEntity,
                new ColumnNameExistenceAwareReadableR2dbcResultReader(resultReader, metadata.columnIndexesByName()),
                Set.of(),
                reader,
                conversionService
            );
        }
        if (storedQuery.getOutParameterBindings().size() == 1) {
            QueryOutParameterBinding out = storedQuery.getOutParameterBindings().get(0);
            return new SqlTypeMapper<>() {
                @Override
                public boolean hasNext(Readable resultSet) {
                    throw new IllegalStateException("Not supported!");
                }

                @Override
                public @Nullable R map(Readable object, Class<R> type) throws DataAccessException {
                    Object value = resultReader.readDynamic(object, out.name(), out.dataType());
                    if (value == null) {
                        return null;
                    }
                    if (type.isInstance(value)) {
                        return type.cast(value);
                    }
                    return conversionService.convert(value, type).orElse(null);
                }

                @Override
                public @Nullable Object read(Readable object, String name) {
                    throw new IllegalStateException("Not supported!");
                }
            };
        }
        throw new DataAccessException("Expected Oracle RETURNING mapper for result type: " + storedQuery.getResultType().getName());
    }

    @SuppressWarnings("unchecked")
    private <T> SqlResultEntityTypeMapper<Readable, T> getOracleReturningEntityMapper(SqlStoredQuery<T, ?> storedQuery) {
        return (SqlResultEntityTypeMapper<Readable, T>) createOracleReturningMapper(storedQuery);
    }

    private int getJsonGeneratedIdOutParameterIndex(SqlStoredQuery<?, ?> storedQuery) {
        return countQueryPlaceholders(storedQuery.getQuery()) - 1;
    }

    private int countQueryPlaceholders(String query) {
        int placeholders = 0;
        for (int i = 0; i < query.length(); i++) {
            if (query.charAt(i) == '?') {
                placeholders++;
            }
        }
        return placeholders;
    }

    private <R> Mono<R> executeAndMapOracleReturningSingle(Statement statement, Dialect dialect, Function<Readable, R> mapper) {
        return Flux.from(statement.execute())
            .flatMap(result -> Flux.from(result.map(mapper)))
            .onErrorResume(errorHandler(dialect))
            .as(DefaultR2dbcRepositoryOperations::toSingleResult);
    }

    private <R> Mono<R> executeAndMapOracleReturningSingleNullable(Statement statement, Dialect dialect, Function<Readable, @Nullable R> mapper) {
        return Flux.from(statement.execute())
            .flatMap(result -> Flux.from(result.map(readable -> Mono.justOrEmpty(mapper.apply(readable)))).flatMap(t -> t))
            .onErrorResume(errorHandler(dialect))
            .as(DefaultR2dbcRepositoryOperations::toSingleResult);
    }

    /**
     * Reactive operations implementation.
     */
    private final class DefaultR2dbcReactiveRepositoryOperations implements ReactorReactiveRepositoryOperations {

        @Override
        public <T> Mono<Boolean> exists(@NonNull PreparedQuery<T, Boolean> pq) {
            SqlPreparedQuery<T, Boolean> preparedQuery = getSqlPreparedQuery(pq);
            return executeReadMono(preparedQuery, connection -> {
                Statement statement = prepareStatement(connection::createStatement, preparedQuery, false, true);
                preparedQuery.bindParameters(new R2dbcParameterBinder(connection, statement, preparedQuery));
                return executeAndMapEachRow(statement, row -> true).collectList()
                    .map(records -> !records.isEmpty() && records.stream().allMatch(v -> v));
            });
        }

        @NonNull
        @Override
        public <T, R> Mono<R> findOne(@NonNull PreparedQuery<T, R> pq) {
            SqlPreparedQuery<T, R> preparedQuery = getSqlPreparedQuery(pq);
            return executeReadMono(preparedQuery, connection -> {
                boolean isTextSearchResults = preparedQuery.getResultType().equals(io.micronaut.data.model.search.SearchResults.class);
                boolean isSearchResults = isTextSearchResults || preparedQuery.getResultType().equals(SearchResults.class);
                Statement statement = prepareStatement(connection::createStatement, preparedQuery, false, !isSearchResults);
                preparedQuery.bindParameters(new R2dbcParameterBinder(connection, statement, preparedQuery));

                if (isSearchResults) {
                    return executeAndMapSearchResults(statement, preparedQuery, isTextSearchResults);
                }

                SqlTypeMapper<Row, R> mapper = createMapper(preparedQuery, Row.class);
                if (mapper instanceof SqlResultEntityTypeMapper<Row, R> entityTypeMapper) {
                    final boolean hasJoins = !preparedQuery.getJoinPaths().isEmpty();
                    if (!hasJoins) {
                        // An optional embedded projection is mapped to null when none of its columns is set
                        return executeAndMapEachRowNullable(statement, entityTypeMapper::readEntityOrNull);
                    }
                    SqlResultEntityTypeMapper.PushingMapper<Row, R> rowsMapper = entityTypeMapper.readOneMapper();
                    return executeAndMapEachRow(statement, row -> {
                        rowsMapper.processRow(row);
                        return "";
                    }).collectList().flatMap(ignore -> Mono.justOrEmpty(rowsMapper.getResult()));
                }
                return executeAndMapEachRowNullable(statement, row -> mapper.map(row, preparedQuery.getResultType()));
            });
        }

        @SuppressWarnings("unchecked")
        private <T, R> Mono<R> executeAndMapSearchResults(Statement statement, SqlPreparedQuery<T, R> preparedQuery, boolean textSearchResults) {
            RuntimePersistentEntity<T> persistentEntity = preparedQuery.getPersistentEntity();
            SearchResultsMapper<Row, T> searchResultsMapper = createSearchResultsResultMapper(preparedQuery, Row.class);
            Class<T> entityType = persistentEntity.getIntrospection().getBeanType();

            if (textSearchResults) {
                return executeAndMapEachRowNullable(statement, row -> searchResultsMapper.mapOneSearchResult(row, entityType))
                    .collectList()
                    .map(results -> (R) io.micronaut.data.model.search.SearchResults.of(results));
            }
            return executeAndMapEachRowNullable(statement, row -> searchResultsMapper.mapOne(row, entityType))
                .collectList()
                .map(results -> (R) SearchResults.of(results));
        }

        @NonNull
        @Override
        public <T, R> Flux<R> findAll(@NonNull PreparedQuery<T, R> pq) {
            SqlPreparedQuery<T, R> preparedQuery = getSqlPreparedQuery(pq);
            return executeReadFlux(preparedQuery, connection -> {
                Statement statement = prepareStatement(connection::createStatement, preparedQuery, false, false);
                // Apply fetch size hint if present (driver may ignore)
                int fetchSize = preparedQuery.getAnnotationMetadata().intValue(Fetch.class).orElse(defaultFetchSize);
                if (fetchSize > 0) {
                    try {
                        statement = statement.fetchSize(fetchSize);
                    } catch (Throwable ignored) {
                        // Some drivers may not support fetchSize; ignore
                    }
                }
                preparedQuery.bindParameters(new R2dbcParameterBinder(connection, statement, preparedQuery));

                SqlTypeMapper<Row, R> mapper = createMapper(preparedQuery, Row.class);
                if (mapper instanceof SqlResultEntityTypeMapper<Row, R> entityTypeMapper) {
                    Set<JoinPath> joinFetchPaths = preparedQuery.getJoinPaths();
                    RuntimePersistentEntity<T> persistentEntity = preparedQuery.getPersistentEntity();
                    boolean onlySingleEndedJoins = isOnlySingleEndedJoins(persistentEntity, joinFetchPaths);
                    if (!onlySingleEndedJoins) {
                        // Joins included - multiple rows are needed to construct an entity - cannot stream
                        SqlResultEntityTypeMapper.PushingMapper<Row, List<R>> rowsMapper = entityTypeMapper.readManyMapper();
                        return executeAndMapEachRow(statement, row -> {
                            rowsMapper.processRow(row);
                            return "";
                        }).collectList().flatMapIterable(ignore -> rowsMapper.getResult());
                    }
                    // An optional embedded projection is skipped when none of its columns is set
                    return executeAndMapEachRowNullable(statement, entityTypeMapper::readEntityOrNull);
                }
                return executeAndMapEachRowNullable(statement, row -> mapper.map(row, preparedQuery.getResultType()));
            });
        }

        @NonNull
        @Override
        public Mono<Number> executeUpdate(@NonNull PreparedQuery<?, Number> pq) {
            SqlPreparedQuery<?, Number> preparedQuery = getSqlPreparedQuery(pq);
            return executeWriteMono(preparedQuery, connection -> {
                Statement statement = prepareStatement(connection::createStatement, preparedQuery, true, true);
                Dialect dialect = preparedQuery.getDialect();
                preparedQuery.bindParameters(new R2dbcParameterBinder(connection, statement, preparedQuery));
                return executeAndGetRowsUpdatedSingle(statement, dialect)
                    .flatMap((Number rowsUpdated) -> {
                        if (QUERY_LOG.isTraceEnabled()) {
                            QUERY_LOG.trace("Update operation updated {} records", rowsUpdated);
                        }
                        if (preparedQuery.isOptimisticLock()) {
                            checkOptimisticLocking(1, rowsUpdated);
                        }
                        Argument<?> argument = preparedQuery.getResultArgument().getFirstTypeVariable().orElse(null);
                        if (argument != null) {
                            if (argument.isVoid() || argument.getType() == Void.class) {
                                return Mono.empty();
                            } else if (argument.getType().isInstance(rowsUpdated)) {
                                return Mono.just(rowsUpdated);
                            } else {
                                return Mono.just((Number) columnIndexResultSetReader.convertRequired(rowsUpdated, argument));
                            }
                        }
                        return Mono.just(rowsUpdated);
                    });
            });
        }

        @NonNull
        @Override
        public Mono<Number> executeDelete(@NonNull PreparedQuery<?, Number> preparedQuery) {
            return executeUpdate(preparedQuery);
        }

        @NonNull
        @Override
        public <R> Flux<R> execute(@NonNull PreparedQuery<?, R> pq) {
            SqlPreparedQuery<?, R> preparedQuery = getSqlPreparedQuery(pq);
            return executeWriteFlux(preparedQuery, connection -> {
                if (preparedQuery.isProcedure()) {
                    Statement statement = prepareStatement(connection::createStatement, preparedQuery, true, true);
                    R2dbcParameterBinder binder = new R2dbcParameterBinder(connection, statement, preparedQuery);
                    preparedQuery.bindParameters(binder);
                    if (!preparedQuery.getResultArgument().isVoid()) {
                        statement = statement.bind(binder.currentIndex(), Parameters.out(preparedQuery.getResultType()));
                    }
                    if (preparedQuery.getResultArgument().isVoid()) {
                        return executeAndGetRowsUpdated(statement).thenMany(Flux.empty());
                    }
                    return executeAndMapEachReadable(statement, preparedQuery.getDialect(), readable -> readable.get(0, preparedQuery.getResultType()));
                } else {
                    Statement statement = prepareStatement(connection::createStatement, preparedQuery, true, false);
                    R2dbcParameterBinder binder = new R2dbcParameterBinder(connection, statement, preparedQuery);
                    preparedQuery.bindParameters(binder);

                    if (isOracleReturningQuery(preparedQuery)) {
                        return executeOracleReturningPreparedQuery(statement, preparedQuery, binder.currentIndex());
                    }
                    SqlTypeMapper<Row, R> mapper = createMapper(preparedQuery, Row.class);
                    if (mapper instanceof SqlResultEntityTypeMapper<Row, R> entityTypeMapper) {
                        final boolean hasJoins = !preparedQuery.getJoinPaths().isEmpty();
                        if (!hasJoins) {
                            return executeAndMapEachRow(statement, entityTypeMapper::readEntity).onErrorResume(errorHandler(preparedQuery.getDialect()));
                        }
                        SqlResultEntityTypeMapper.PushingMapper<Row, List<R>> rowsMapper = entityTypeMapper.readManyMapper();
                        return executeAndMapEachRow(statement, row -> {
                            rowsMapper.processRow(row);
                            return "";
                        }).collectList().flatMapIterable(ignore -> rowsMapper.getResult()).onErrorResume(errorHandler(preparedQuery.getDialect()));
                    }
                    return executeAndMapEachRowNullable(statement, row -> mapper.map(row, preparedQuery.getResultType())).onErrorResume(errorHandler(preparedQuery.getDialect()));
                }
            });
        }

        @NonNull
        @Override
        public <T> Mono<Number> delete(@NonNull DeleteOperation<T> operation) {
            return executeWriteMono(operation, status -> {
                final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final R2dbcOperationContext ctx = createContext(operation, status, storedQuery);
                R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, storedQuery.getPersistentEntity(), operation.getEntity(), storedQuery);
                op.delete();
                return op.getRowsUpdated();
            });
        }

        @Override
        @NonNull
        public <E, R> Mono<R> deleteReturning(@NonNull DeleteReturningOperation<E, R> operation) {
            return executeWriteMono(operation, connection -> {
                final SqlStoredQuery<E, R> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final R2dbcOperationContext ctx = createContext(operation, connection, storedQuery);
                return deleteReturning(ctx, storedQuery, operation.getEntity());
            });
        }

        @Override
        @NonNull
        public <E, R> Flux<R> deleteAllReturning(@NonNull DeleteReturningBatchOperation<E, R> operation) {
            return executeWriteFlux(operation, connection -> {
                final SqlStoredQuery<E, R> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final R2dbcOperationContext ctx = createContext(operation, connection, storedQuery);
                return concatMono(
                    operation.split().stream()
                        .map(deleteOp -> deleteReturning(ctx, storedQuery, deleteOp.getEntity()))
                );
            });
        }

        private <E, R> Mono<R> deleteReturning(R2dbcOperationContext ctx, SqlStoredQuery<E, R> storedQuery, E entity) {
            R2dbcDeleteReturningOperations<E, R> op = new R2dbcDeleteReturningOperations<>(ctx, storedQuery, entity);
            op.delete();
            return op.getResult();
        }

        @NonNull
        @Override
        public <T> Flux<T> persistAll(@NonNull InsertBatchOperation<T> operation) {
            return executeWriteFlux(operation, status -> {
                final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final RuntimePersistentEntity<T> persistentEntity = storedQuery.getPersistentEntity();
                final R2dbcOperationContext ctx = createContext(operation, status, storedQuery);
                if (!isSupportsBatchInsert(persistentEntity, storedQuery)) {
                    return concatMono(
                        operation.split().stream()
                            .map(persistOp -> {
                                R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, storedQuery, persistentEntity, persistOp.getEntity(), true);
                                op.persist();
                                return op.getEntity();
                            })
                    );
                } else {
                    R2dbcEntitiesOperations<T> op = new R2dbcEntitiesOperations<>(ctx, storedQuery, persistentEntity, operation, true);
                    op.persist();
                    return op.getEntities();
                }
            });
        }

        @NonNull
        @Override
        public <T, R> Mono<R> findOptional(@NonNull PreparedQuery<T, R> preparedQuery) {
            return findOne(preparedQuery);
        }

        @NonNull
        @Override
        public <T> Mono<T> persist(@NonNull InsertOperation<T> operation) {
            return executeWriteMono(operation, status -> {
                final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final R2dbcOperationContext ctx = createContext(operation, status, storedQuery);
                R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, storedQuery, storedQuery.getPersistentEntity(), operation.getEntity(), true);
                op.persist();
                return op.getEntity();
            });
        }

        @NonNull
        @Override
        public <T> Mono<T> update(@NonNull UpdateOperation<T> operation) {
            return executeWriteMono(operation, status -> {
                final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final R2dbcOperationContext ctx = createContext(operation, status, storedQuery);
                boolean upsert = isUpsertOperation(storedQuery);
                R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, storedQuery, storedQuery.getPersistentEntity(),
                    operation.getEntity(), upsert);
                if (upsert) {
                    op.upsert();
                } else {
                    op.update();
                }
                return op.getEntity();
            });
        }

        private <R> Mono<R> executeWriteMono(@NonNull PreparedDataOperation<?> operation,
                                             @NonNull Function<Connection, Publisher<R>> entityOperation) {
            return withConnectionMono(operation, true, connection -> Mono.fromDirect(entityOperation.apply(connection)));
        }

        private <R> Flux<R> executeWriteFlux(@NonNull PreparedDataOperation<?> operation,
                                             @NonNull Function<Connection, Flux<R>> entityOperation) {
            return withConnectionFlux(operation, true, entityOperation);
        }

        private <R> Mono<R> executeReadMono(@NonNull PreparedDataOperation<?> operation,
                                            @NonNull Function<Connection, Publisher<R>> entityOperation) {
            return withConnectionMono(operation, false, connection -> Mono.fromDirect(entityOperation.apply(connection)));
        }

        private <R> Flux<R> executeReadFlux(@NonNull PreparedDataOperation<?> operation,
                                            @NonNull Function<Connection, Flux<R>> entityOperation) {
            return withConnectionFlux(operation, false, entityOperation);
        }

        private <R> Flux<R> withConnectionFlux(@NonNull PreparedDataOperation<?> operation,
                                               boolean isWrite,
                                               @NonNull Function<Connection, Flux<R>> callback) {
            @SuppressWarnings("unchecked")
            ReactiveTransactionStatus<Connection> tx = operation
                    .getParameterInRole(R2dbcRepository.PARAMETER_TX_STATUS_ROLE, ReactiveTransactionStatus.class).orElse(null);
            if (tx != null) {
                try {
                    return Flux.deferContextual(contextView -> {
                        PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(contextView).orElse(PropagatedContext.empty());
                        return tx.propagate(propagatedContext, () -> callback.apply(tx.getConnection()));
                    });
                } catch (Exception e) {
                    return Flux.error(new TransactionSystemException("Error invoking doInTransaction handler: " + e.getMessage(), e));
                }
            }
            return connectionOperations.withConnectionFlux(
                isWrite ? ConnectionDefinition.DEFAULT : ConnectionDefinition.READ_ONLY,
                status -> Flux.deferContextual(contextView -> {
                    PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(contextView).orElse(PropagatedContext.empty());
                    return status.propagate(propagatedContext, () -> callback.apply(status.getConnection()));
                })
            );
        }

        private <R> Mono<R> withConnectionMono(@NonNull PreparedDataOperation<?> operation,
                                               boolean isWrite,
                                               @NonNull Function<Connection, Mono<R>> callback) {
            @SuppressWarnings("unchecked")
            ReactiveTransactionStatus<Connection> tx = operation
                    .getParameterInRole(R2dbcRepository.PARAMETER_TX_STATUS_ROLE, ReactiveTransactionStatus.class).orElse(null);
            if (tx != null) {
                try {
                    return Mono.deferContextual(contextView -> {
                        PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(contextView).orElse(PropagatedContext.empty());
                        return tx.propagate(propagatedContext, () -> callback.apply(tx.getConnection()));
                    });
                } catch (Exception e) {
                    return Mono.error(new TransactionSystemException("Error invoking doInTransaction handler: " + e.getMessage(), e));
                }
            }
            return connectionOperations.withConnectionMono(
                isWrite ? ConnectionDefinition.DEFAULT : ConnectionDefinition.READ_ONLY,
                status -> Mono.deferContextual(contextView -> {
                    PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(contextView).orElse(PropagatedContext.empty());
                    return status.propagate(propagatedContext, () -> callback.apply(status.getConnection()));
                })
            );
        }

        @NonNull
        @Override
        public <T> Mono<Number> deleteAll(DeleteBatchOperation<T> operation) {
            return executeWriteMono(operation, connection -> {
                final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                RuntimePersistentEntity<T> persistentEntity = storedQuery.getPersistentEntity();
                final R2dbcOperationContext ctx = createContext(operation, connection, storedQuery);
                // Batch deletes are supported by every dialect (isSupportsBatchDelete)
                R2dbcEntitiesOperations<T> op = new R2dbcEntitiesOperations<>(ctx, persistentEntity, operation, storedQuery);
                op.delete();
                return op.getRowsUpdated();
            });
        }

        @NonNull
        @Override
        public <T> Flux<T> updateAll(@NonNull UpdateBatchOperation<T> operation) {
            return executeWriteFlux(operation, connection -> {
                final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
                final R2dbcOperationContext ctx = createContext(operation, connection, storedQuery);
                final RuntimePersistentEntity<T> persistentEntity = storedQuery.getPersistentEntity();
                boolean upsert = isUpsertOperation(storedQuery);
                if (!isSupportsBatchUpdate(persistentEntity, storedQuery)) {
                    return concatMono(
                        operation.split().stream()
                            .map(updateOp -> {
                                R2dbcEntityOperations<T> op = new R2dbcEntityOperations<>(ctx, storedQuery, persistentEntity, updateOp.getEntity(), upsert);
                                if (upsert) {
                                    op.upsert();
                                } else {
                                    op.update();
                                }
                                return op.getEntity();
                            })
                    );
                }
                R2dbcEntitiesOperations<T> op = new R2dbcEntitiesOperations<>(ctx, storedQuery, persistentEntity, operation, upsert);
                if (upsert) {
                    op.upsert();
                } else {
                    op.update();
                }
                return op.getEntities();
            });
        }

        private <T> R2dbcOperationContext createContext(EntityOperation<T> operation, Connection connection, SqlStoredQuery<T, ?> storedQuery) {
            return new R2dbcOperationContext(operation.getAnnotationMetadata(), operation.getInvocationContext(), operation.getRepositoryType(), storedQuery.getDialect(), connection);
        }

        @NonNull
        @Override
        public <T> Mono<T> findOptional(@NonNull Class<T> type, @NonNull Object id) {
            throw new UnsupportedOperationException("The findOptional method by ID is not supported. Execute the SQL query directly");
        }

        @NonNull
        @Override
        public <R> Mono<Page<R>> findPage(@NonNull PagedQuery<R> pagedQuery) {
            if (pagedQuery instanceof PreparedQuery<?, ?> pg) {
                PreparedQuery<R, R> preparedQuery = (PreparedQuery<R, R>) pg;
                Pageable pageable = preparedQuery.getPageable();
                return findAll(preparedQuery)
                    .collectList()
                    .map(results -> {
                        if (pageable.getMode() == Pageable.Mode.OFFSET) {
                            return Page.of(results, pageable, -1L);
                        }
                        if (preparedQuery instanceof DefaultSqlPreparedQuery<?, ?> sqlPreparedQuery) {
                            List<Pageable.Cursor> cursors;
                            List<Object> resultList = (List<Object>) results;
                            if (preparedQuery.getResultDataType() == DataType.ENTITY) {
                                cursors = sqlPreparedQuery.createCursors(resultList, pageable);
                            } else if (sqlPreparedQuery.isDtoProjection()) {
                                RuntimePersistentEntity<Object> runtimePersistentEntity = (RuntimePersistentEntity<Object>) getEntity(sqlPreparedQuery.getResultType());
                                cursors = sqlPreparedQuery.createCursors(resultList, pageable, runtimePersistentEntity);
                            } else {
                                throw new IllegalStateException("CursoredPage cannot produce projection result");
                            }
                            return CursoredPage.of(results, pageable, cursors, -1L);
                        }
                        throw new UnsupportedOperationException("Only offset pageable mode is supported by this query implementation");
                    });
            }
            throw new UnsupportedOperationException("The findPage method is not supported. Execute the SQL query directly");
        }

        @NonNull
        @Override
        public <T> Mono<T> findOne(@NonNull Class<T> type, @NonNull Object id) {
            throw new UnsupportedOperationException("The findOne method by ID is not supported. Execute the SQL query directly");
        }

        @NonNull
        @Override
        public <T> Mono<Long> count(PagedQuery<T> pagedQuery) {
            throw new UnsupportedOperationException("The count method without an explicit query is not supported. Use findAll(PreparedQuery) instead");
        }

        @NonNull
        @Override
        public <T> Flux<T> findAll(PagedQuery<T> pagedQuery) {
            throw new UnsupportedOperationException("The findAll method without an explicit query is not supported. Use findAll(PreparedQuery) instead");
        }

        @Override
        public ConversionService getConversionService() {
            return conversionService;
        }
    }

    private final class R2dbcParameterBinder implements BindableParametersStoredQuery.Binder {

        private final Connection connection;
        private final Statement ps;
        private final SqlStoredQuery<?, ?> sqlStoredQuery;

        private int index = 0;

        private R2dbcParameterBinder(R2dbcOperationContext ctx, Statement ps, SqlStoredQuery<?, ?> sqlStoredQuery) {
            this(ctx.connection, ps, sqlStoredQuery);
        }

        private R2dbcParameterBinder(Connection connection, Statement ps, SqlStoredQuery<?, ?> sqlStoredQuery) {
            this.connection = connection;
            this.ps = ps;
            this.sqlStoredQuery = sqlStoredQuery;
        }

        @Override
        public Object autoPopulateRuntimeProperty(RuntimePersistentProperty<?> persistentProperty, @Nullable Object previousValue) {
            return runtimeEntityRegistry.autoPopulateRuntimeProperty(persistentProperty, previousValue);
        }

        @Nullable
        @Override
        public Object convert(@Nullable Object value, @Nullable RuntimePersistentProperty<?> property) {
            if (property == null) {
                return value;
            }
            AttributeConverter<Object, Object> converter = property.getConverter();
            if (converter != null) {
                return converter.convertToPersistedValue(value, createTypeConversionContext(property, property.getArgument()));
            }
            return value;
        }

        @Override
        @Nullable
        public Object convert(@Nullable Class<?> converterClass, @Nullable Object value, @Nullable Argument<?> argument) {
            if (converterClass == null) {
                return value;
            }
            AttributeConverter<Object, Object> converter = attributeConverterRegistry.getConverter(converterClass);
            ConversionContext conversionContext = createTypeConversionContext(null, argument);
            return converter.convertToPersistedValue(value, conversionContext);
        }

        private ConversionContext createTypeConversionContext(@Nullable RuntimePersistentProperty<?> property,
                                                              @Nullable Argument<?> argument) {
            if (property != null) {
                return new RuntimePersistentPropertyR2dbcCC(connection, DatabaseType.from(sqlStoredQuery.getDialect()), property);
            }
            if (argument != null) {
                return new ArgumentR2dbcCC(connection, DatabaseType.from(sqlStoredQuery.getDialect()), argument);
            }
            return new R2dbcConversionContextImpl(connection, DatabaseType.from(sqlStoredQuery.getDialect()));
        }

        @Override
        public void bindOne(QueryParameterBinding binding, @Nullable Object value) {
            JsonDataType jsonDataType = null;
            if (binding.getDataType() == DataType.JSON) {
                jsonDataType = binding.getJsonDataType();
            }
            setStatementParameter(ps, index, binding.getDataType(), jsonDataType, value, sqlStoredQuery);
            index++;
        }

        @Override
        public void bindMany(QueryParameterBinding binding, Collection<Object> values) {
            for (Object value : values) {
                bindOne(binding, value);
            }

        }

        @Override
        public int currentIndex() {
            return index;
        }
    }

    private final class R2dbcEntityOperations<T> extends AbstractReactiveEntityOperations<R2dbcOperationContext, T, RuntimeException> {
        private final SqlStoredQuery<T, ?> storedQuery;

        private R2dbcEntityOperations(R2dbcOperationContext ctx, RuntimePersistentEntity<T> persistentEntity, T entity, SqlStoredQuery<T, ?> storedQuery) {
            this(ctx, storedQuery, persistentEntity, entity, false);
        }

        private R2dbcEntityOperations(R2dbcOperationContext ctx, SqlStoredQuery<T, ?> storedQuery, RuntimePersistentEntity<T> persistentEntity, T entity, boolean insert) {
            super(ctx,
                DefaultR2dbcRepositoryOperations.this.cascadeOperations,
                DefaultR2dbcRepositoryOperations.this.conversionService,
                entityEventRegistry,
                persistentEntity, entity, insert);
            this.storedQuery = storedQuery;
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            data = data.map(d -> {
                if (d.vetoed) {
                    return d;
                }
                d.previousValues = storedQuery.collectAutoPopulatedPreviousValues(d.entity);
                return d;
            });
        }

        private Statement prepare(Connection connection) throws RuntimeException {
            if (storedQuery instanceof SqlPreparedQuery<T, ?> sqlPreparedQuery) {
                data = data.map(d -> {
                    if (d.vetoed) {
                        return d;
                    }
                    sqlPreparedQuery.prepare(d.entity);
                    return d;
                });
            }
            LOG.debug(storedQuery.getQuery());
            Statement statement = connection.createStatement(storedQuery.getQuery());
            if (shouldReadGeneratedId(storedQuery, hasGeneratedId)) {
                if (isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                    return statement;
                } else if (storedQuery.getOperationType() != OperationType.INSERT_RETURNING) {
                    return statement.returnGeneratedValues(persistentEntity.getIdentity().getPersistedName());
                }
            }
            return statement;
        }

        private void setParameters(Statement stmt, SqlStoredQuery<T, ?> storedQuery) {
            data = data.flatMap(d -> {
                if (d.vetoed) {
                    return Mono.just(d);
                }
                return Mono.deferContextual(contextView -> {
                    return ReactorPropagation.findPropagatedContext(contextView).orElse(PropagatedContext.empty()).propagate(() -> {
                        R2dbcParameterBinder binder = new R2dbcParameterBinder(ctx, stmt, storedQuery);
                        storedQuery.bindParameters(binder, ctx.invocationContext, d.entity, d.previousValues);
                        if (isOracleReturningQuery(storedQuery)) {
                            OracleR2dbcReturningSupport.bindOracleReturningOutParameters(stmt, storedQuery, binder.currentIndex());
                        } else if (shouldReadGeneratedId(storedQuery, hasGeneratedId)
                            && isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                            stmt.bind(getJsonGeneratedIdOutParameterIndex(storedQuery), Parameters.out(R2dbcType.NUMERIC));
                        }
                        return Mono.just(d);
                    });
                });
            });
        }

        private <T> Mono<T> executeAndMapEachRowSingle(Statement statement, Dialect dialect, Function<Row, T> mapper) {
            return executeAndMapEachRow(statement, mapper).onErrorResume(errorHandler(dialect)).as(DefaultR2dbcRepositoryOperations::toSingleResult);
        }

        @Override
        protected void execute() throws RuntimeException {
            if (QUERY_LOG.isDebugEnabled()) {
                QUERY_LOG.debug("Executing SQL query: {}", storedQuery.getQuery());
            }
            if (isUpsertReturningOperation(storedQuery)) {
                executeUpsertReturning();
                return;
            }
            Statement statement = prepare(ctx.connection);
            setParameters(statement, storedQuery);
            // DELETE_RETURNING is handled by R2dbcDeleteReturningOperations.
            if (storedQuery.getOperationType() == OperationType.INSERT_RETURNING
                || storedQuery.getOperationType() == OperationType.UPDATE_RETURNING) {
                data = data.flatMap(d -> {
                    if (d.vetoed) {
                        return Mono.just(d);
                    }
                    SqlTypeMapper<Row, ?> mapper = createMapper(storedQuery, Row.class);
                    if (!(mapper instanceof SqlResultEntityTypeMapper<?, ?> rawEntityTypeMapper)) {
                        return Mono.error(new DataAccessException("Expected entity mapper for returning operation: " + storedQuery.getQuery()));
                    }
                    @SuppressWarnings("unchecked")
                    SqlResultEntityTypeMapper<Readable, T> entityTypeMapper = isOracleReturningQuery(storedQuery)
                        ? getOracleReturningEntityMapper(storedQuery)
                        : (SqlResultEntityTypeMapper<Readable, T>) (SqlResultEntityTypeMapper<?, ?>) rawEntityTypeMapper;
                    Mono<T> result = isOracleReturningQuery(storedQuery)
                        ? executeAndMapOracleReturningSingle(statement, ctx.dialect, entityTypeMapper::readEntity)
                        : executeAndMapEachRowSingle(statement, ctx.dialect, row -> entityTypeMapper.readEntity(row));
                    Mono<Data> updated = result.map(entity -> {
                        d.entity = entity;
                        d.rowsUpdated = 1;
                        return d;
                    });
                    // no row is returned for a stale version, which is reported below
                    return storedQuery.isOptimisticLock() ? updated.defaultIfEmpty(d) : updated;
                });
            } else if (shouldReadGeneratedId(storedQuery, hasGeneratedId)) {
                data = data.flatMap(d -> {
                    if (d.vetoed) {
                        return Mono.just(d);
                    }
                    RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
                    Function<Object, Data> idMapper = id -> {
                        BeanProperty<T, Object> property = identity.getProperty();
                        d.entity = updateEntityId(property, d.entity, id);
                        return d;
                    };
                    if (isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                        return Flux.from(statement.execute()).flatMap(result -> Flux.from(result.map(outParameters -> outParameters.get(0, Object.class))))
                            .onErrorResume(errorHandler(ctx.dialect)).map(idMapper).last();
                    } else {
                        return executeAndMapEachRowSingle(statement, ctx.dialect, row -> columnIndexResultSetReader.readDynamic(row, 0, identity.getDataType()))
                            .map(idMapper)
                            .switchIfEmpty(isUpsertOperation(storedQuery) ? Mono.just(d) : Mono.empty());
                    }
                });
            } else {
                data = data.flatMap(d -> {
                    if (d.vetoed) {
                        return Mono.just(d);
                    }
                    return executeAndGetRowsUpdatedSingle(statement, ctx.dialect).map(rowsUpdated -> {
                        d.rowsUpdated = rowsUpdated.longValue();
                        return d;
                    });
                });
            }
            if (storedQuery.isOptimisticLock()) {
                data = data.map(d -> {
                    if (d.vetoed) {
                        return d;
                    }
                    checkOptimisticLocking(1, d.rowsUpdated);
                    return d;
                });
            }
        }

        private void executeUpsertReturning() {
            R2dbcUpsertReturningExecutor executor = upsertReturningExecutors.get(storedQuery.getDialect());
            if (executor == null) {
                throw new DataAccessException("No upsert returning executor is available for dialect: " + storedQuery.getDialect());
            }
            BeanProperty<T, Object> identityProperty = persistentEntity.getIdentity().getProperty();
            data = data.flatMap(d -> {
                if (d.vetoed) {
                    return Mono.just(d);
                }
                SqlStoredQuery<T, ?> entityStoredQuery = prepareStoredQuery(storedQuery, d.entity);
                Statement statement = ctx.connection.createStatement(entityStoredQuery.getQuery());
                int inputParameterCount = bindUpsertParameters(ctx, statement, entityStoredQuery, d.entity, d.previousValues);
                return executor.execute(statement, entityStoredQuery, d.entity, inputParameterCount)
                    .onErrorResume(throwable -> Mono.from(
                        DefaultR2dbcRepositoryOperations.this.<Object>errorHandler(entityStoredQuery.getDialect()).apply(throwable)
                    ))
                    .map(generatedId -> {
                        d.entity = updateEntityId(identityProperty, d.entity, generatedId);
                        // The executor emits only after it has read exactly one generated identity.
                        d.rowsUpdated = 1;
                        return d;
                    });
            });
        }
    }

    /**
     * Deletes one entity with a query that returns the deleted row.
     *
     * @param <T> The entity type
     * @param <R> The result type
     */
    private final class R2dbcDeleteReturningOperations<T, R> extends AbstractReactiveEntityOperations<R2dbcOperationContext, T, RuntimeException> {
        private final SqlStoredQuery<T, R> storedQuery;
        private final boolean returnsEntity;
        // the result, when it is not the entity
        @Nullable
        private R projection;

        private R2dbcDeleteReturningOperations(R2dbcOperationContext ctx, SqlStoredQuery<T, R> storedQuery, T entity) {
            super(ctx,
                DefaultR2dbcRepositoryOperations.this.cascadeOperations,
                DefaultR2dbcRepositoryOperations.this.conversionService,
                entityEventRegistry,
                storedQuery.getPersistentEntity(), entity, false);
            this.storedQuery = storedQuery;
            this.returnsEntity = persistentEntity.getIntrospection().getBeanType().isAssignableFrom(storedQuery.getResultType());
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            data = data.map(d -> {
                d.previousValues = storedQuery.collectAutoPopulatedPreviousValues(d.entity);
                return d;
            });
        }

        @Override
        protected void execute() {
            data = data.flatMap(d -> {
                if (d.vetoed) {
                    return Mono.just(d);
                }
                return Mono.deferContextual(contextView ->
                    ReactorPropagation.findPropagatedContext(contextView).orElse(PropagatedContext.empty()).propagate(() -> deleteRow(d)));
            });
        }

        @SuppressWarnings("unchecked")
        private Mono<Data> deleteRow(Data d) {
            boolean oracleReturning = isOracleReturningQuery(storedQuery);
            String countingQuery = oracleReturning ? OracleReturningRowCount.addTo(storedQuery.getQuery()) : null;
            String query = countingQuery != null ? countingQuery : storedQuery.getQuery();
            if (QUERY_LOG.isDebugEnabled()) {
                QUERY_LOG.debug("Executing SQL query: {}", query);
            }
            Statement statement = ctx.connection.createStatement(query);
            R2dbcParameterBinder binder = new R2dbcParameterBinder(ctx, statement, storedQuery);
            storedQuery.bindParameters(binder, ctx.invocationContext, d.entity, d.previousValues);
            // An empty optional is a deleted row without a value for the projection
            Mono<Optional<R>> row;
            if (oracleReturning) {
                row = executeOracleDelete(statement, binder.currentIndex(), countingQuery != null);
            } else {
                SqlTypeMapper<Row, R> mapper = createMapper(storedQuery, Row.class);
                row = executeAndMapEachRow(statement, r -> Optional.ofNullable(mapper.map(r, storedQuery.getResultType())))
                    .onErrorResume(errorHandler(ctx.dialect))
                    .as(DefaultR2dbcRepositoryOperations::toSingleResult);
            }
            Mono<Data> deleted = row.map(result -> {
                if (returnsEntity) {
                    d.entity = (T) result.orElseThrow(() -> new DataAccessException("Missing result data of the deleted entity: " + persistentEntity.getName()));
                } else {
                    projection = result.orElse(null);
                }
                d.rowsUpdated = 1;
                return d;
            });
            if (storedQuery.isOptimisticLock()) {
                // no row is returned for a stale version
                return deleted.switchIfEmpty(Mono.fromRunnable(() -> checkOptimisticLocking(1, 0)));
            }
            return deleted;
        }

        /**
         * @param statement   The statement, with its IN parameters bound
         * @param startIndex  The index of the first OUT parameter
         * @param rowsCounted Whether the statement returns the number of deleted rows
         * @return The deleted row, as an empty optional if it has no value for the projection, or empty if no row was deleted
         */
        private Mono<Optional<R>> executeOracleDelete(Statement statement, int startIndex, boolean rowsCounted) {
            Statement oracleStatement = OracleR2dbcReturningSupport.bindOracleReturningOutParameters(statement, storedQuery, startIndex);
            if (rowsCounted) {
                OracleR2dbcReturningSupport.bindRowCount(oracleStatement, storedQuery, startIndex);
            }
            SqlTypeMapper<Readable, R> mapper = createOracleReturningMapper(storedQuery);
            List<Integer> identityIndexes = !rowsCounted && returnsEntity
                ? getOracleReturningMetadata(storedQuery).identityColumnIndexes(persistentEntity)
                : List.of();
            return executeAndMapOracleReturningSingleNullable(oracleStatement, ctx.dialect, readable -> {
                boolean rowDeleted = rowsCounted
                    ? OracleR2dbcReturningSupport.hasChangedRow(readable, storedQuery)
                    : OracleR2dbcReturningSupport.hasIdentity(readable, identityIndexes);
                return rowDeleted ? Optional.ofNullable(mapper.map(readable, storedQuery.getResultType())) : null;
            });
        }

        /**
         * @return The deleted row, or empty if a listener vetoed the removal or no row was deleted
         */
        @SuppressWarnings("unchecked")
        private Mono<R> getResult() {
            if (returnsEntity) {
                return (Mono<R>) getEntity();
            }
            return getEntity().flatMap(entity -> Mono.justOrEmpty(projection));
        }
    }

    private final class R2dbcEntitiesOperations<T> extends AbstractReactiveEntitiesOperations<R2dbcOperationContext, T, RuntimeException> {

        private final SqlStoredQuery<T, ?> storedQuery;

        private R2dbcEntitiesOperations(R2dbcOperationContext ctx, RuntimePersistentEntity<T> persistentEntity, Iterable<T> entities, SqlStoredQuery storedQuery) {
            this(ctx, storedQuery, persistentEntity, entities, false);
        }

        private R2dbcEntitiesOperations(R2dbcOperationContext ctx, SqlStoredQuery storedQuery, RuntimePersistentEntity<T> persistentEntity, Iterable<T> entities, boolean insert) {
            super(ctx,
                DefaultR2dbcRepositoryOperations.this.cascadeOperations,
                DefaultR2dbcRepositoryOperations.this.conversionService,
                entityEventRegistry,
                persistentEntity, entities, insert);
            this.storedQuery = storedQuery;
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            entities = entities.map(list -> {
                for (Data d : list) {
                    if (d.vetoed) {
                        continue;
                    }
                    d.previousValues = storedQuery.collectAutoPopulatedPreviousValues(d.entity);
                }
                return list;
            });
        }

        private void setParameters(Statement stmt, SqlStoredQuery<T, ?> storedQuery) {
            AtomicBoolean isFirst = new AtomicBoolean(true);
            entities = entities.map(list -> {
                for (Data d : list) {
                    if (d.vetoed) {
                        continue;
                    }
                    if (isFirst.get()) {
                        isFirst.set(false);
                    } else {
                        // https://github.com/r2dbc/r2dbc-spi/issues/259
                        stmt.add();
                    }
                    storedQuery.bindParameters(new R2dbcParameterBinder(ctx, stmt, storedQuery), ctx.invocationContext, d.entity, d.previousValues);
                }
                return list;
            });
        }

        @Override
        protected void execute() throws RuntimeException {
            if (QUERY_LOG.isDebugEnabled()) {
                QUERY_LOG.debug("Executing SQL query: {}", storedQuery.getQuery());
            }
            if (isUpsertReturningOperation(storedQuery)) {
                executeUpsertReturning();
                return;
            }
            if (storedQuery.getOperationType() == OperationType.INSERT_RETURNING) {
                entities = entities.flatMap(list -> {
                    SqlTypeMapper<Row, ?> mapper = createMapper(storedQuery, Row.class);
                    if (!(mapper instanceof SqlResultEntityTypeMapper<?, ?> rawEntityTypeMapper)) {
                        return Mono.error(new DataAccessException("Expected entity mapper for INSERT_RETURNING operation: " + storedQuery.getQuery()));
                    }
                    return Flux.fromIterable(list)
                        .concatMap((Data d) -> {
                            if (d.vetoed) {
                                return Mono.just(d);
                            }
                            SqlStoredQuery<T, ?> entityStoredQuery = prepareStoredQuery(storedQuery, d.entity);
                            Statement statement = ctx.connection.createStatement(entityStoredQuery.getQuery());
                            R2dbcParameterBinder binder = new R2dbcParameterBinder(ctx, statement, entityStoredQuery);
                            entityStoredQuery.bindParameters(binder, ctx.invocationContext, d.entity, d.previousValues);
                            if (isOracleReturningQuery(entityStoredQuery)) {
                                statement = OracleR2dbcReturningSupport.bindOracleReturningOutParameters(statement, entityStoredQuery, binder.currentIndex());
                            }
                            @SuppressWarnings("unchecked")
                            SqlResultEntityTypeMapper<Readable, T> entityTypeMapper = isOracleReturningQuery(entityStoredQuery)
                                ? getOracleReturningEntityMapper(entityStoredQuery)
                                : (SqlResultEntityTypeMapper<Readable, T>) (SqlResultEntityTypeMapper<?, ?>) rawEntityTypeMapper;
                            Mono<T> result = isOracleReturningQuery(entityStoredQuery)
                                ? executeAndMapOracleReturningSingle(statement, ctx.dialect, entityTypeMapper::readEntity)
                                : executeAndMapEachRow(statement, readable -> entityTypeMapper.readEntity(readable))
                                .onErrorResume(errorHandler(ctx.dialect))
                                .as(DefaultR2dbcRepositoryOperations::toSingleResult);
                            return result.map(entity -> {
                                d.entity = entity;
                                return d;
                            });
                        })
                        .collectList();
                });
                return;
            }
            Statement statement;
            if (shouldReadGeneratedId(storedQuery, hasGeneratedId)) {
                statement = ctx.connection.createStatement(storedQuery.getQuery());
                if (isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                    statement.bind(getJsonGeneratedIdOutParameterIndex(storedQuery), Parameters.out(R2dbcType.NUMERIC));
                } else if (storedQuery.getOperationType() != OperationType.INSERT_RETURNING) {
                    statement.returnGeneratedValues(persistentEntity.getIdentity().getPersistedName());
                }
            } else {
                statement = ctx.connection.createStatement(storedQuery.getQuery());
            }
            setParameters(statement, storedQuery);
            if (shouldReadGeneratedId(storedQuery, hasGeneratedId)) {
                entities = entities
                    .flatMap(list -> {
                        List<Data> notVetoedEntities = list.stream().filter(this::notVetoed).toList();
                        if (notVetoedEntities.isEmpty()) {
                            return Mono.just(notVetoedEntities);
                        }
                        Function<Row, Object> idMapper;
                        if (isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                            idMapper = row -> row.get(0, Object.class);
                        } else {
                            idMapper = row -> columnIndexResultSetReader.readDynamic(row, 0, persistentEntity.getIdentity().getDataType());
                        }
                        Mono<List<Object>> ids = executeAndMapEachRowInResultOrder(statement, idMapper).collectList();

                        return ids.flatMap(idList -> {
                            // The ids are matched to the entities by position, which a surplus id makes unreliable
                            if (idList.size() > notVetoedEntities.size()) {
                                throw new DataAccessException("Expected " + notVetoedEntities.size() + " generated IDs, one for each inserted entity, but the database returned " + idList.size());
                            }
                            Iterator<Object> iterator = idList.iterator();
                            ListIterator<Data> resultIterator = notVetoedEntities.listIterator();
                            RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
                            while (resultIterator.hasNext()) {
                                Data d = resultIterator.next();
                                if (!iterator.hasNext()) {
                                    throw new DataAccessException("Failed to generate ID for entity: " + d.entity);
                                } else {
                                    Object id = iterator.next();
                                    d.entity = updateEntityId(identity.getProperty(), d.entity, id);
                                }
                            }
                            return Mono.just(list);
                        });
                    });
            } else {
                Mono<Tuple2<List<Data>, Long>> entitiesWithRowsUpdated = entities
                    .flatMap(list -> {
                        List<Data> notVetoedEntities = list.stream().filter(this::notVetoed).toList();
                        if (notVetoedEntities.isEmpty()) {
                            return Mono.just(Tuples.of(list, 0L));
                        }
                        return executeAndGetRowsUpdated(statement)
                            .onErrorResume(errorHandler(ctx.dialect))
                            .map(Number::longValue)
                            .reduce(0L, Long::sum)
                            .map(rowsUpdated -> {
                                if (storedQuery.isOptimisticLock()) {
                                    checkOptimisticLocking(notVetoedEntities.size(), rowsUpdated);
                                }
                                return Tuples.of(list, rowsUpdated);
                            });
                    }).cache();
                entities = entitiesWithRowsUpdated.flatMap(t -> Mono.just(t.getT1()));
                rowsUpdated = entitiesWithRowsUpdated.map(Tuple2::getT2);
            }
        }

        private void executeUpsertReturning() {
            R2dbcUpsertReturningExecutor executor = upsertReturningExecutors.get(storedQuery.getDialect());
            if (executor == null) {
                throw new DataAccessException("No upsert returning executor is available for dialect: " + storedQuery.getDialect());
            }
            BeanProperty<T, Object> identityProperty = persistentEntity.getIdentity().getProperty();
            Mono<Tuple2<List<Data>, Long>> upsertedEntities = entities.flatMap(list -> Flux.fromIterable(list)
                .concatMap(d -> {
                    if (d.vetoed) {
                        return Mono.just(Tuples.of(d, 0L));
                    }
                    SqlStoredQuery<T, ?> entityStoredQuery = prepareStoredQuery(storedQuery, d.entity);
                    Statement statement = ctx.connection.createStatement(entityStoredQuery.getQuery());
                    int inputParameterCount = bindUpsertParameters(ctx, statement, entityStoredQuery, d.entity, d.previousValues);
                    return executor.execute(statement, entityStoredQuery, d.entity, inputParameterCount)
                        .onErrorResume(throwable -> Mono.from(
                            DefaultR2dbcRepositoryOperations.this.<Object>errorHandler(entityStoredQuery.getDialect()).apply(throwable)
                        ))
                        .map(generatedId -> {
                            d.entity = updateEntityId(identityProperty, d.entity, generatedId);
                            // The executor emits only after it has read exactly one generated identity.
                            return Tuples.of(d, 1L);
                        });
                })
                .collectList()
                .map(results -> Tuples.of(
                    results.stream().map(Tuple2::getT1).toList(),
                    results.stream().mapToLong(Tuple2::getT2).sum()
                )))
                .cache();
            entities = upsertedEntities.map(Tuple2::getT1);
            rowsUpdated = upsertedEntities.map(Tuple2::getT2);
        }
    }

    protected static class R2dbcOperationContext extends OperationContext {

        private final Connection connection;
        private final Dialect dialect;
        @Nullable
        private final InvocationContext<?, ?> invocationContext;

        /**
         * The default constructor.
         *
         * @param annotationMetadata the annotation metadata
         * @param invocationContext  the invocation context
         * @param repositoryType     the repository type
         * @param dialect            the dialect
         * @param connection         the connection
         */
        public R2dbcOperationContext(AnnotationMetadata annotationMetadata, @Nullable InvocationContext<?, ?> invocationContext, Class<?> repositoryType, Dialect dialect, Connection connection) {
            super(annotationMetadata, repositoryType);
            this.dialect = dialect;
            this.connection = connection;
            this.invocationContext = invocationContext;
        }
    }

    private static final class RuntimePersistentPropertyR2dbcCC extends R2dbcConversionContextImpl implements RuntimePersistentPropertyConversionContext {

        private final RuntimePersistentProperty<?> property;

        public RuntimePersistentPropertyR2dbcCC(Connection connection, DatabaseType databaseType, RuntimePersistentProperty<?> property) {
            super(ConversionContext.of(property.getArgument()), connection, databaseType);
            this.property = property;
        }

        @Override
        public RuntimePersistentProperty<?> getRuntimePersistentProperty() {
            return property;
        }
    }

    static final class ArgumentR2dbcCC extends R2dbcConversionContextImpl implements ArgumentConversionContext<Object> {

        private final Argument argument;

        public ArgumentR2dbcCC(Connection connection, DatabaseType databaseType, Argument<?> argument) {
            super(ConversionContext.of(argument), connection, databaseType);
            this.argument = argument;
        }

        @Override
        public Argument<Object> getArgument() {
            return argument;
        }
    }

    private static class R2dbcConversionContextImpl extends AbstractConversionContext
        implements R2dbcConversionContext {

        private final Connection connection;
        private final DatabaseType databaseType;

        public R2dbcConversionContextImpl(Connection connection, DatabaseType databaseType) {
            this(ConversionContext.DEFAULT, connection, databaseType);
        }

        public R2dbcConversionContextImpl(ConversionContext conversionContext, Connection connection, DatabaseType databaseType) {
            super(conversionContext);
            this.connection = connection;
            this.databaseType = databaseType;
        }

        @Override
        public Connection getConnection() {
            return connection;
        }

        @Override
        public DatabaseType getDatabaseType() {
            return databaseType;
        }
    }

    /**
     * The connection with its state when it was opened.
     *
     * @param connection    The connection
     * @param state         The state to restore before the connection is closed
     * @param schemaSetting The schema setting to restore before the connection is closed, once the connection is switched to the schema of a tenant
     */
    private record StatefulConnection(Connection connection, R2dbcConnectionState state, AtomicReference<String> schemaSetting) {
    }
}
