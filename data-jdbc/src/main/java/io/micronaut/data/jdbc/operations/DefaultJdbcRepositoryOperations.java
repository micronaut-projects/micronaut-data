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
package io.micronaut.data.jdbc.operations;

import io.micronaut.aop.InvocationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.runtime.convert.DatabaseType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.ArgumentUtils;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.annotation.Fetch;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.ConnectionSynchronization;
import io.micronaut.data.connection.annotation.Connectable;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.DataIntegrityViolationException;
import io.micronaut.data.exceptions.EntityExistsException;
import io.micronaut.data.exceptions.NonUniqueResultException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.jdbc.config.DataJdbcConfiguration;
import io.micronaut.data.jdbc.convert.JdbcConversionContext;
import io.micronaut.data.jdbc.exceptions.JdbcExceptionUtils;
import io.micronaut.data.jdbc.mapper.ColumnIndexCallableResultReader;
import io.micronaut.data.jdbc.mapper.ColumnIndexResultSetReader;
import io.micronaut.data.jdbc.mapper.ColumnNameExistenceAwareResultSetReader;
import io.micronaut.data.jdbc.mapper.ColumnNameResultSetReader;
import io.micronaut.data.jdbc.mapper.FlatEntityMappingPlan;
import io.micronaut.data.jdbc.mapper.FlatEntityResultSetMapper;
import io.micronaut.data.jdbc.mapper.JdbcQueryStatement;
import io.micronaut.data.jdbc.mapper.JdbcTupleMapper;
import io.micronaut.data.jdbc.mapper.SqlResultConsumer;
import io.micronaut.data.jdbc.runtime.ConnectionCallback;
import io.micronaut.data.jdbc.runtime.PreparedStatementCallback;
import io.micronaut.data.model.CursoredPage;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.JoinPath;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;
import io.micronaut.data.model.runtime.EntityOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.model.vector.search.SearchResults;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import io.micronaut.data.operations.DeleteReturningRepositoryOperations;
import io.micronaut.data.operations.async.AsyncCapableRepository;
import io.micronaut.data.operations.reactive.ReactiveCapableRepository;
import io.micronaut.data.operations.reactive.ReactiveRepositoryOperations;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.convert.RuntimePersistentPropertyConversionContext;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.mapper.DTOMapper;
import io.micronaut.data.runtime.mapper.ResultConsumer;
import io.micronaut.data.runtime.mapper.ResultReader;
import io.micronaut.data.runtime.mapper.TypeMapper;
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper;
import io.micronaut.data.runtime.mapper.sql.SqlTypeMapper;
import io.micronaut.data.runtime.multitenancy.SchemaTenantResolver;
import io.micronaut.data.runtime.operations.ExecutorAsyncOperations;
import io.micronaut.data.runtime.operations.ExecutorReactiveOperations;
import io.micronaut.data.runtime.operations.internal.AbstractSyncEntitiesOperations;
import io.micronaut.data.runtime.operations.internal.AbstractSyncEntityOperations;
import io.micronaut.data.runtime.operations.internal.ExecutorServiceResolver;
import io.micronaut.data.runtime.operations.internal.OperationContext;
import io.micronaut.data.runtime.operations.internal.SynchronizedLazyValue;
import io.micronaut.data.runtime.operations.internal.SyncCascadeOperations;
import io.micronaut.data.runtime.operations.internal.query.BindableParametersStoredQuery;
import io.micronaut.data.runtime.operations.internal.sql.AbstractSqlRepositoryOperations;
import io.micronaut.data.runtime.operations.internal.sql.DefaultSqlPreparedQuery;
import io.micronaut.data.runtime.operations.internal.sql.SqlBatchSupport;
import io.micronaut.data.runtime.operations.internal.sql.SqlBatchSupport.JdbcBatchInsertMode;
import io.micronaut.data.runtime.operations.internal.sql.SqlBatchSupport.JdbcBatchMetadata;
import io.micronaut.data.runtime.operations.internal.sql.SqlJsonColumnMapperProvider;
import io.micronaut.data.runtime.operations.internal.sql.SqlPreparedQuery;
import io.micronaut.data.runtime.operations.internal.sql.SqlStoredQuery;
import io.micronaut.data.runtime.support.AbstractConversionContext;
import io.micronaut.json.JsonMapper;
import io.micronaut.transaction.TransactionOperations;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Named;
import jakarta.persistence.Tuple;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Implementation of {@link JdbcRepositoryOperations}.
 *
 * @author graemerocher
 * @author Denis Stepanov
 * @since 1.0.0
 */
@EachBean(DataSource.class)
@Internal
public final class DefaultJdbcRepositoryOperations extends AbstractSqlRepositoryOperations<ResultSet, PreparedStatement, SQLException> implements
    JdbcRepositoryOperations,
    DeleteReturningRepositoryOperations,
    AsyncCapableRepository,
    ReactiveCapableRepository,
    AutoCloseable,
    SyncCascadeOperations.SyncCascadeOperationsHelper<DefaultJdbcRepositoryOperations.JdbcOperationContext> {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultJdbcRepositoryOperations.class);

    private final ConnectionOperations<Connection> connectionOperations;
    private final TransactionOperations<Connection> transactionOperations;
    private final DataSource dataSource;
    private final SynchronizedLazyValue<ExecutorAsyncOperations> asyncOperations = new SynchronizedLazyValue<>();
    private final ExecutorServiceResolver executorServiceResolver;
    private final SyncCascadeOperations<JdbcOperationContext> cascadeOperations;
    private final DataJdbcConfiguration jdbcConfiguration;
    /**
     * The flat mapping plan of every entity read so far, empty for an entity without one, so that an entity is
     * examined once.
     */
    private final Map<RuntimePersistentEntity<?>, Optional<FlatEntityMappingPlan<?>>> flatEntityMappingPlans = new ConcurrentHashMap<>();
    @Nullable
    private final SchemaTenantResolver schemaTenantResolver;
    private final JdbcSchemaHandler schemaHandler;
    // The connections whose schema is restored when they are closed
    private final Set<ConnectionStatus<Connection>> schemaRestoringConnections = ConcurrentHashMap.newKeySet();
    private final ColumnIndexCallableResultReader columnIndexCallableResultReader;
    private final Map<Dialect, List<SqlExceptionMapper>> sqlExceptionMappers = new EnumMap<>(Dialect.class);
    private final AtomicReference<JdbcBatchMetadata> cachedJdbcBatchMetadata = new AtomicReference<>();
    private final Set<DialectTargetVersion> checkedTargetVersions = ConcurrentHashMap.newKeySet();
    // The last SQL target version normalized for a statement, a datasource normally has one
    @SuppressWarnings("java:S3077") // NormalizedTargetVersion is an immutable record
    @Nullable
    private volatile NormalizedTargetVersion lastTargetVersion;
    // This @EachBean(DataSource.class) instance caches the successfully resolved version per datasource.
    private final SynchronizedLazyValue<DatabaseVersion> databaseVersion = new SynchronizedLazyValue<>();
    private final Map<Dialect, JdbcUpsertReturningExecutor> upsertReturningExecutors = new EnumMap<>(Dialect.class);

    private final Integer defaultFetchSize;
    @Nullable
    private final Integer findAllFetchSize;

    /**
     * Default constructor.
     *
     * @param dataSourceName              The data source name
     * @param jdbcConfiguration           The jdbcConfiguration
     * @param dataSource                  The datasource
     * @param connectionOperations        The connection operations
     * @param transactionOperations       The JDBC operations for the data source
     * @param executorService             The executor service
     * @param beanContext                 The bean context
     * @param dateTimeProvider            The dateTimeProvider
     * @param entityRegistry              The entity registry
     * @param conversionService           The conversion service
     * @param attributeConverterRegistry  The attribute converter registry
     * @param schemaTenantResolver        The schema tenant resolver
     * @param schemaHandler               The schema handler
     * @param jsonMapper                  The JSON mapper
     * @param sqlJsonColumnMapperProvider The SQL JSON column mapper provider
     * @param conversionContextFactory    The conversion context factory
     * @param upsertReturningExecutorList The dialect-specific upsert returning executors
     * @param sqlExceptionMapperList The SQL exception mapper list
     */
    @Internal
    @SuppressWarnings("ParameterNumber")
    DefaultJdbcRepositoryOperations(@Parameter String dataSourceName,
                                    @Parameter DataJdbcConfiguration jdbcConfiguration,
                                    DataSource dataSource,
                                    @Parameter ConnectionOperations<Connection> connectionOperations,
                                    @Parameter TransactionOperations<Connection> transactionOperations,
                                    @Named("io") @Nullable ExecutorService executorService,
                                    BeanContext beanContext,
                                    @NonNull DateTimeProvider dateTimeProvider,
                                    RuntimeEntityRegistry entityRegistry,
                                    DataConversionService conversionService,
                                    AttributeConverterRegistry attributeConverterRegistry,
                                    @Nullable SchemaTenantResolver schemaTenantResolver,
                                    JdbcSchemaHandler schemaHandler,
                                    @Nullable JsonMapper jsonMapper,
                                    SqlJsonColumnMapperProvider<ResultSet> sqlJsonColumnMapperProvider,
                                    @Parameter JdbcDatabaseConversionContextFactory conversionContextFactory,
                                    List<JdbcUpsertReturningExecutor> upsertReturningExecutorList,
                                    List<SqlExceptionMapper> sqlExceptionMapperList) {

        super(
            dataSourceName,
            new ColumnNameResultSetReader(conversionService),
            new ColumnIndexResultSetReader(conversionService),
            new JdbcQueryStatement(conversionService, jdbcConfiguration),
            dateTimeProvider,
            entityRegistry,
            beanContext,
            conversionService,
            attributeConverterRegistry,
            jsonMapper,
            sqlJsonColumnMapperProvider,
            conversionContextFactory);
        this.schemaTenantResolver = schemaTenantResolver;
        this.schemaHandler = schemaHandler;
        this.connectionOperations = connectionOperations;
        ArgumentUtils.requireNonNull("dataSource", dataSource);
        ArgumentUtils.requireNonNull("transactionOperations", transactionOperations);
        this.dataSource = dataSource;
        this.transactionOperations = transactionOperations;
        this.executorServiceResolver = new ExecutorServiceResolver(executorService);
        this.cascadeOperations = new SyncCascadeOperations<>(conversionService, this);
        this.jdbcConfiguration = jdbcConfiguration;
        this.columnIndexCallableResultReader = new ColumnIndexCallableResultReader(conversionService);
        for (JdbcUpsertReturningExecutor executor : upsertReturningExecutorList) {
            upsertReturningExecutors.put(executor.getDialect(), executor);
        }
        if (CollectionUtils.isNotEmpty(sqlExceptionMapperList)) {
            for (SqlExceptionMapper sqlExceptionMapper : sqlExceptionMapperList) {
                Dialect dialect = sqlExceptionMapper.getDialect();
                List<SqlExceptionMapper> dialectSqlExceptionMapperList = sqlExceptionMappers.get(dialect);
                if (dialectSqlExceptionMapperList == null) {
                    dialectSqlExceptionMapperList = new ArrayList<>();
                }
                dialectSqlExceptionMapperList.add(sqlExceptionMapper);
                sqlExceptionMappers.put(dialect, dialectSqlExceptionMapperList);
            }
        }

        this.defaultFetchSize = jdbcConfiguration.getDefaultFetchSize();
        this.findAllFetchSize = jdbcConfiguration.getFindAllFetchSize();
    }

    @Override
    protected ResultReader<ResultSet, String> createColumnNameResultSetReaderWithColumnExistenceAware() {
        return new ColumnNameExistenceAwareResultSetReader(columnNameResultSetReader);
    }

    /**
     * {@inheritDoc}
     *
     * <p>A query returning, without joins, an entity the annotation processor generated a row mapper for or marked
     * as flat (see {@link io.micronaut.data.annotation.FlatEntity}) is mapped by a {@link FlatEntityResultSetMapper}.
     * Everything else is mapped by the general mapper.</p>
     */
    @Override
    protected <E, R> SqlTypeMapper<ResultSet, R> createMapper(SqlStoredQuery<E, R> preparedQuery, Class<ResultSet> rsType) {
        if (preparedQuery.getResultDataType() == DataType.ENTITY
            && !preparedQuery.getResultType().equals(SearchResults.class)
            && preparedQuery.getJoinPaths().isEmpty()
            && !preparedQuery.isOptionalEmbeddedProjection()
            && !isDtoProjection(preparedQuery)
            && !isJsonResult(preparedQuery, preparedQuery.getQueryResultInfo())) {
            RuntimePersistentEntity<R> entity = getEntity(preparedQuery.getResultType());
            FlatEntityMappingPlan<R> plan = (FlatEntityMappingPlan<R>) flatEntityMappingPlans
                .computeIfAbsent(entity, e -> FlatEntityMappingPlan.supports(e) ? Optional.of(FlatEntityMappingPlan.of(e)) : Optional.empty())
                .orElse(null);
            if (plan != null) {
                BiFunction<RuntimePersistentEntity<Object>, Object, Object> loadListener = entity.hasPostLoadEventListeners()
                    ? (loadedEntity, o) -> triggerPostLoad(o, loadedEntity, preparedQuery.getAnnotationMetadata())
                    : null;
                // The general mapper of an entity result that is no JSON or DTO projection is the entity type mapper
                return new FlatEntityResultSetMapper<>(plan, conversionService, loadListener, () -> (SqlResultEntityTypeMapper<ResultSet, R>) super.createMapper(preparedQuery, rsType),
                    getConversionContextFactory(), sqlJsonColumnMapperProvider.getJsonColumnReader(preparedQuery, rsType), columnNameResultSetReader);
            }
        }
        return super.createMapper(preparedQuery, rsType);
    }

    @Override
    protected Integer getFirstResultSetIndex() {
        return 1;
    }

    @Override
    protected SqlTypeMapper<ResultSet, Tuple> createTupleMapper() {
        return new JdbcTupleMapper(conversionService);
    }

    @Override
    public <T> T persistOne(JdbcOperationContext ctx, T value, RuntimePersistentEntity<T> persistentEntity) {
        SqlStoredQuery<T, ?> storedQuery = resolveEntityInsert(ctx.annotationMetadata, ctx.repositoryType, (Class<T>) value.getClass(), persistentEntity);
        JdbcEntityOperations<T> persistOneOp = new JdbcEntityOperations<>(ctx, storedQuery, persistentEntity, value, true);
        persistOneOp.persist();
        return persistOneOp.getEntity();
    }

    @Override
    public <T> List<T> persistBatch(JdbcOperationContext ctx, Iterable<T> values,
                                    RuntimePersistentEntity<T> childPersistentEntity,
                                    Predicate<T> predicate) {
        SqlStoredQuery<T, T> storedQuery = resolveEntityInsert(
            ctx.annotationMetadata,
            ctx.repositoryType,
            childPersistentEntity.getIntrospection().getBeanType(),
            childPersistentEntity
        );
        JdbcEntitiesOperations<T> persistBatchOp = new JdbcEntitiesOperations<>(ctx, childPersistentEntity, values, storedQuery, true);
        persistBatchOp.veto(predicate);
        persistBatchOp.persist();
        return persistBatchOp.getEntities();
    }

    @Override
    public <T> T updateOne(JdbcOperationContext ctx, T value, RuntimePersistentEntity<T> persistentEntity) {
        SqlStoredQuery<T, T> storedQuery = resolveEntityUpdate(ctx.annotationMetadata, ctx.repositoryType, (Class<T>) value.getClass(), persistentEntity);
        JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, persistentEntity, value, storedQuery);
        op.update();
        return op.getEntity();
    }

    @Override
    public void persistManyAssociation(JdbcOperationContext ctx,
                                       RuntimeAssociation runtimeAssociation,
                                       Object value, RuntimePersistentEntity<Object> persistentEntity,
                                       Object child, RuntimePersistentEntity<Object> childPersistentEntity) {
        SqlStoredQuery<Object, ?> storedQuery = resolveSqlInsertAssociation(ctx.repositoryType, runtimeAssociation, persistentEntity, value);
        try {
            new JdbcEntityOperations<>(ctx, childPersistentEntity, child, storedQuery).execute();
        } catch (Exception e) {
            throw new DataAccessException("SQL error executing INSERT: " + e.getMessage(), e);
        }
    }

    @Override
    public void persistManyAssociationBatch(JdbcOperationContext ctx,
                                            RuntimeAssociation runtimeAssociation,
                                            Object value, RuntimePersistentEntity<Object> persistentEntity,
                                            Iterable<Object> child, RuntimePersistentEntity<Object> childPersistentEntity) {
        SqlStoredQuery<Object, ?> storedQuery = resolveSqlInsertAssociation(ctx.repositoryType, runtimeAssociation, persistentEntity, value);
        try {
            JdbcEntitiesOperations<Object> assocOp = new JdbcEntitiesOperations<>(ctx, childPersistentEntity, child, storedQuery);
            assocOp.veto(ctx.persisted::contains);
            assocOp.execute();
        } catch (Exception e) {
            throw new DataAccessException("SQL error executing INSERT: " + e.getMessage(), e);
        }
    }

    @NonNull
    @Override
    public ExecutorAsyncOperations async() {
        return asyncOperations.get(() -> new ExecutorAsyncOperations(
            this,
            executorServiceResolver.get()
        ));
    }

    @NonNull
    @Override
    public ReactiveRepositoryOperations reactive() {
        return new ExecutorReactiveOperations(async(), conversionService);
    }

    @Nullable
    @Override
    public <T, R> R findOne(@NonNull PreparedQuery<T, R> pq) {
        SqlPreparedQuery<T, R> sqlPreparedQuery = getSqlPreparedQuery(pq);
        return executeRead(connection -> findOne(connection, getSqlPreparedQuery(pq)), sqlPreparedQuery.getAnnotationMetadata());
    }

    @Nullable
    private <T, R> R findOne(Connection connection, SqlPreparedQuery<T, R> preparedQuery) {
        boolean isVectorSearchResults = preparedQuery.getResultType().equals(SearchResults.class);
        boolean isTextSearchResults = preparedQuery.getResultType().equals(io.micronaut.data.model.search.SearchResults.class);
        boolean isSearchResults = isVectorSearchResults || isTextSearchResults;
        boolean limitToSingleResult = !isSearchResults && !jdbcConfiguration.isUniqueResultOnFindOne();
        try (PreparedStatement ps = prepareStatement(connection::prepareStatement, preparedQuery, false, limitToSingleResult)) {
            preparedQuery.bindParameters(new JdbcParameterBinder(connection, ps, preparedQuery));
            try (ResultSet rs = ps.executeQuery()) {
                SqlTypeMapper<ResultSet, R> mapper = createMapper(preparedQuery, ResultSet.class);
                R result;
                if (isSearchResults) {
                    result = mapper.map(rs, preparedQuery.getResultType());
                    if (result == null) {
                        result = (R) (isTextSearchResults
                            ? io.micronaut.data.model.search.SearchResults.empty()
                            : SearchResults.of(List.of()));
                    }
                } else if (mapper instanceof SqlResultEntityTypeMapper<ResultSet, R> entityTypeMapper) {
                    result = readOne(rs, preparedQuery, entityTypeMapper.readOneMapper(), !preparedQuery.getJoinPaths().isEmpty());
                } else if (mapper instanceof FlatEntityResultSetMapper<R> flatMapper) {
                    // A flat entity is read without joins; its one mapper, like the general one, invokes the post
                    // load listener only once the result is asked for, after a second row was rejected
                    result = readOne(rs, preparedQuery, flatMapper.readOneMapper(), false);
                } else if (rs.next()) {
                    result = mapper.map(rs, preparedQuery.getResultType());
                    if (jdbcConfiguration.isUniqueResultOnFindOne() && rs.next()) {
                        throw new NonUniqueResultException("Multiple results found for query: " + preparedQuery.getQuery());
                    }
                } else {
                    result = null;
                }
                if (result != null && preparedQuery.hasResultConsumer()) {
                    R finalResult = result;
                    preparedQuery.getParameterInRole(SqlResultConsumer.ROLE, SqlResultConsumer.class)
                        .ifPresent(consumer -> consumer.accept(finalResult, newMappingContext(rs)));
                }
                return result;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Error executing SQL Query: " + e.getMessage(), e);
        }
    }

    private <T, R> List<R> findAll(Connection connection, SqlPreparedQuery<T, R> preparedQuery, boolean applyPageable) {
        boolean returning = isReturningOperation(preparedQuery);
        if (preparedQuery.getDialect() == Dialect.ORACLE && returning) {
            preparedQuery.prepare(null);
            if (QUERY_LOG.isDebugEnabled()) {
                QUERY_LOG.debug("Executing Query: {}", preparedQuery.getQuery());
            }
            try (CallableStatement cs = logSqlId(connection.prepareCall(preparedQuery.getQuery()), preparedQuery.getDialect())) {
                JdbcParameterBinder parameterBinder = new JdbcParameterBinder(connection, cs, preparedQuery);
                preparedQuery.bindParameters(parameterBinder);
                OracleReturningSupport.OutParameterContext outCtx = OracleReturningSupport.registerOutParameters(
                    cs,
                    preparedQuery,
                    parameterBinder.currentIndex() - 1,
                    jdbcConfiguration.getDialect(),
                    oracleReturningDebugLogger()
                );
                cs.execute();
                List<R> result = new ArrayList<>();
                result.add(OracleReturningSupport.createMapper(
                    preparedQuery,
                    outCtx,
                    columnIndexCallableResultReader,
                    jdbcDataConversionService(),
                    jsonMapper,
                    this::resolveOracleReturningEntity,
                    new OracleReturningSupport.DtoEntityResolver() {
                        @Override
                        public RuntimePersistentEntity<?> resolve(AnnotationMetadata annotationMetadata,
                                                                  RuntimePersistentEntity<?> persistentEntity,
                                                                  RuntimePersistentEntity<?> resultPersistentEntity) {
                            return resolveOracleReturningDtoPersistentEntity(annotationMetadata, persistentEntity, resultPersistentEntity);
                        }

                        @Override
                        public boolean isDtoProjection(SqlStoredQuery<?, ?> query) {
                            return DefaultJdbcRepositoryOperations.this.isDtoProjection(query);
                        }
                    },
                    this::triggerOracleReturningPostLoad,
                    getConversionContextFactory()
                ).map(cs, preparedQuery.getResultType()));
                return result;
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, preparedQuery.getDialect(),
                    sqlException -> new DataAccessException("Error executing Oracle SQL RETURNING: " + sqlException.getMessage(), sqlException));
            }
        }
        try (PreparedStatement ps = prepareStatement(connection::prepareStatement, preparedQuery, !applyPageable, false)) {
            if (findAllFetchSize != null) {
                applyFetchSize(ps, findAllFetchSize);
            }
            preparedQuery.bindParameters(new JdbcParameterBinder(connection, ps, preparedQuery));
            return findAll(preparedQuery, ps);
        } catch (SQLException e) {
            if (returning) {
                // A RETURNING query is a modification: classify its constraint violations like the entity operations
                throw sqlExceptionToDataAccessException(e, preparedQuery.getDialect(),
                    sqlException -> new DataAccessException("Error executing SQL Query: " + preparedQuery.getQuery() + " " + sqlException.getMessage(), sqlException));
            }
            throw new DataAccessException("Error executing SQL Query: " + preparedQuery.getQuery() + " " + e.getMessage(), e);
        } catch (Throwable e) {
            throw new DataAccessException("Error executing SQL Query: " + preparedQuery.getQuery() + " " + e.getMessage(), e);
        }
    }

    /**
     * Reads the single entity of the result set with a pushing mapper of either entity mapper.
     */
    @Nullable
    private <T, R> R readOne(ResultSet rs,
                             SqlPreparedQuery<T, R> preparedQuery,
                             SqlResultEntityTypeMapper.PushingMapper<ResultSet, R> oneMapper,
                             boolean hasJoins) throws SQLException {
        if (rs.next()) {
            oneMapper.processRow(rs);
        }
        if (hasJoins) {
            while (rs.next()) {
                oneMapper.processRow(rs);
            }
        } else if (jdbcConfiguration.isUniqueResultOnFindOne() && rs.next()) {
            throw new NonUniqueResultException("Multiple results found for query: " + preparedQuery.getQuery());
        }
        return oneMapper.getResult();
    }

    /**
     * Reads every entity of the result set with a pushing mapper of either entity mapper.
     */
    @NonNull
    private <R> List<R> readMany(ResultSet rs, SqlResultEntityTypeMapper.PushingMapper<ResultSet, List<R>> manyMapper) throws SQLException {
        while (rs.next()) {
            manyMapper.processRow(rs);
        }
        List<R> result = manyMapper.getResult();
        return result == null ? List.of() : result;
    }

    private <T, R> List<R> findAll(SqlStoredQuery<T, R> sqlStoredQuery, PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            return findAll(sqlStoredQuery, rs);
        }
    }

    @NonNull
    private <T, R> List<R> findAll(SqlStoredQuery<T, R> sqlStoredQuery, ResultSet rs) throws SQLException {
        SqlTypeMapper<ResultSet, R> mapper = createMapper(sqlStoredQuery, ResultSet.class);
        List<R> result;
        if (mapper instanceof SqlResultEntityTypeMapper<ResultSet, R> entityTypeMapper) {
            result = readMany(rs, entityTypeMapper.readManyMapper());
        } else if (mapper instanceof FlatEntityResultSetMapper<R> flatMapper) {
            // The many mapper skips a row the entity cannot be read from and invokes the post load listener on
            // every entity once all rows are read, as the general one does
            result = readMany(rs, flatMapper.readManyMapper());
        } else {
            result = new ArrayList<>();
            while (rs.next()) {
                result.add(
                    mapper.map(rs, sqlStoredQuery.getResultType())
                );
            }
        }
        if (sqlStoredQuery.hasResultConsumer() && sqlStoredQuery instanceof PreparedQuery<?, ?> preparedQuery) {
            List<R> finalResult = result;
            preparedQuery.getParameterInRole(SqlResultConsumer.ROLE, SqlResultConsumer.class)
                .ifPresent(consumer -> consumer.accept(finalResult, newMappingContext(rs)));
        }
        return result;
    }

    @Override
    public <T> boolean exists(@NonNull PreparedQuery<T, Boolean> pq) {
        SqlPreparedQuery<T, Boolean> preparedQuery = getSqlPreparedQuery(pq);
        return executeRead(connection -> {
            try {
                try (PreparedStatement ps = prepareStatement(connection::prepareStatement, preparedQuery, false, true)) {
                    preparedQuery.bindParameters(new JdbcParameterBinder(connection, ps, preparedQuery));
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next();
                    }
                }
            } catch (SQLException e) {
                throw new DataAccessException("Error executing SQL query: " + e.getMessage(), e);
            }
        }, preparedQuery.getAnnotationMetadata());
    }

    @NonNull
    @Override
    public <T, R> Stream<R> findStream(@NonNull PreparedQuery<T, R> preparedQuery) {
        Optional<ConnectionStatus<Connection>> connectionStatus = connectionOperations.findConnectionStatus();
        if (connectionStatus.isPresent()) {
            return findStream(preparedQuery, connectionStatus.get().getConnection(), false);
        }
        return findAll(preparedQuery).stream();
    }

    // Errors are caught only to close the JDBC resources, and are always rethrown
    @SuppressWarnings({"java:S1181"})
    private <T, R> Stream<R> findStream(@NonNull PreparedQuery<T, R> pq, Connection connection, boolean closeConnection) {
        SqlPreparedQuery<T, R> preparedQuery = getSqlPreparedQuery(pq);
        RuntimePersistentEntity<T> persistentEntity = preparedQuery.getPersistentEntity();
        Class<R> resultType = preparedQuery.getResultType();
        AtomicBoolean finished = new AtomicBoolean();

        PreparedStatement preparing = null;
        try {
            preparing = prepareStatement(connection::prepareStatement, preparedQuery, false, false);
            // Apply fetch size hint if present
            int fetchSize = preparedQuery.getAnnotationMetadata().intValue(Fetch.class).orElse(this.defaultFetchSize);
            applyFetchSize(preparing, fetchSize);
            preparedQuery.bindParameters(new JdbcParameterBinder(connection, preparing, preparedQuery));
        } catch (Exception e) {
            // No stream is returned, so the caller can't close the statement
            throw closeAfterFailure(new DataAccessException("SQL Error preparing Query: " + e.getMessage(), e),
                connection, preparing, null, finished, closeConnection);
        } catch (Error e) {
            throw closeAfterFailure(e, connection, preparing, null, finished, closeConnection);
        }
        PreparedStatement ps = preparing;

        ResultSet openedRs = null;
        ResultSet rs;
        try {
            openedRs = ps.executeQuery();
            rs = openedRs;
            SqlResultConsumer<R> sqlMappingConsumer = preparedQuery.hasResultConsumer() ? preparedQuery.getParameterInRole(SqlResultConsumer.ROLE, SqlResultConsumer.class).orElse(null) : null;
            SqlTypeMapper<ResultSet, R> resultMapper = createMapper(preparedQuery, ResultSet.class);
            if (resultMapper instanceof SqlResultEntityTypeMapper<ResultSet, R> entityTypeMapper) {
                Set<JoinPath> joinFetchPaths = preparedQuery.getJoinPaths();
                boolean onlySingleEndedJoins = isOnlySingleEndedJoins(persistentEntity, joinFetchPaths);
                // Cannot stream ResultSet for "many" joined query
                if (!onlySingleEndedJoins) {
                    SqlResultEntityTypeMapper.PushingMapper<ResultSet, List<R>> manyMapper = entityTypeMapper.readManyMapper();
                    while (rs.next()) {
                        manyMapper.processRow(rs);
                    }
                    List<R> result = manyMapper.getResult();
                    // A mapping failure is handled below, so that a failure to close doesn't replace it
                    closeResultSet(connection, ps, rs, finished, closeConnection);
                    return result == null ? Stream.of() : result.stream();
                }
            }

            Spliterator<R> spliterator = new Spliterators.AbstractSpliterator<>(Long.MAX_VALUE,
                    Spliterator.ORDERED | Spliterator.IMMUTABLE) {
                @Override
                public boolean tryAdvance(Consumer<? super R> action) {
                    if (finished.get()) {
                        return false;
                    }
                    R o;
                    try {
                        if (!resultMapper.hasNext(rs)) {
                            closeResultSet(connection, ps, rs, finished, closeConnection);
                            return false;
                        }
                        o = resultMapper.map(rs, resultType);
                        if (sqlMappingConsumer != null) {
                            sqlMappingConsumer.accept(o, newMappingContext(rs));
                        }
                    } catch (RuntimeException e) {
                        // The caller might not close the stream after a failure
                        throw closeAfterFailure(e, connection, ps, rs, finished, closeConnection);
                    } catch (Error e) {
                        throw closeAfterFailure(e, connection, ps, rs, finished, closeConnection);
                    }
                    action.accept(o);
                    return true;
                }
            };
            return StreamSupport.stream(spliterator, false)
                .onClose(() -> closeResultSet(connection, ps, rs, finished, closeConnection));
        } catch (Exception e) {
            throw closeAfterFailure(new DataAccessException("SQL Error executing Query: " + e.getMessage(), e),
                connection, ps, openedRs, finished, closeConnection);
        } catch (Error e) {
            // No stream is returned, so the caller can't close the resources
            throw closeAfterFailure(e, connection, ps, openedRs, finished, closeConnection);
        }
    }

    private void closeResultSet(Connection connection, @Nullable PreparedStatement ps, @Nullable ResultSet rs, AtomicBoolean finished, boolean closeConnection) {
        SQLException closeFailure = closeResources(connection, ps, rs, finished, closeConnection);
        if (closeFailure != null) {
            throw new DataAccessException("Error closing JDBC result stream: " + closeFailure.getMessage(), closeFailure);
        }
    }

    /**
     * Applies a positive fetch size hint, ignoring a driver that doesn't support it.
     */
    private static void applyFetchSize(PreparedStatement ps, int fetchSize) {
        if (fetchSize > 0) {
            try {
                ps.setFetchSize(fetchSize);
            } catch (SQLException _) {
                // The fetch size is only a hint
            }
        }
    }

    private <X extends Throwable> X closeAfterFailure(X failure, Connection connection, @Nullable PreparedStatement ps,
                                                      @Nullable ResultSet rs, AtomicBoolean finished, boolean closeConnection) {
        SQLException closeFailure = closeResources(connection, ps, rs, finished, closeConnection);
        if (closeFailure != null) {
            failure.addSuppressed(closeFailure);
        }
        return failure;
    }

    @Override
    protected <T, R> PreparedStatement prepareStatement(StatementSupplier<PreparedStatement> statementFunction,
                                                        @NonNull PreparedQuery<T, R> preparedQuery,
                                                        boolean isUpdate,
                                                        boolean isSingleResult) throws SQLException {
        PreparedStatement statement = super.prepareStatement(statementFunction, preparedQuery, isUpdate, isSingleResult);
        return logSqlId(statement, getSqlPreparedQuery(preparedQuery).getDialect());
    }

    /**
     * Logs the SQL ID of an Oracle statement, see {@link OracleSqlIdLogger}. The statement of another dialect isn't
     * probed for an Oracle statement. The default {@link Dialect#ANSI} dialect of a data source without a configured
     * dialect can be an Oracle data source, its statements are probed.
     *
     * @param statement The statement
     * @param dialect   The dialect of the statement
     * @param <S>       The statement type
     * @return The statement
     */
    static <S extends Statement> S logSqlId(S statement, Dialect dialect) {
        if (dialect == Dialect.ORACLE || dialect == Dialect.ANSI) {
            OracleSqlIdLogger.log(statement);
        }
        return statement;
    }

    /**
     * Closes the result set, the statement and, if owned, the connection. Each one is closed even if closing
     * an earlier one fails.
     *
     * @return The first failure, with any later ones suppressed, or null
     */
    @Nullable
    private SQLException closeResources(Connection connection, @Nullable PreparedStatement ps, @Nullable ResultSet rs,
                                        AtomicBoolean finished, boolean closeConnection) {
        if (!finished.compareAndSet(false, true)) {
            return null;
        }
        SQLException failure = null;
        if (rs != null) {
            try {
                rs.close();
            } catch (SQLException e) {
                failure = e;
            }
        }
        if (ps != null) {
            try {
                ps.close();
            } catch (SQLException e) {
                failure = addFailure(failure, e);
            }
        }
        if (closeConnection) {
            try {
                connection.close();
            } catch (SQLException e) {
                failure = addFailure(failure, e);
            }
        }
        return failure;
    }

    private static SQLException addFailure(@Nullable SQLException failure, SQLException e) {
        if (failure == null) {
            return e;
        }
        failure.addSuppressed(e);
        return failure;
    }

    @NonNull
    @Override
    public <T, R> List<R> findAll(@NonNull PreparedQuery<T, R> preparedQuery) {
        SqlPreparedQuery<T, R> sqlPreparedQuery = getSqlPreparedQuery(preparedQuery);
        return executeRead(connection -> findAll(connection, sqlPreparedQuery, true), sqlPreparedQuery.getAnnotationMetadata());
    }

    @NonNull
    @Override
    public Optional<Number> executeUpdate(@NonNull PreparedQuery<?, Number> pq) {
        SqlPreparedQuery<?, Number> preparedQuery = getSqlPreparedQuery(pq);
        return executeWrite(connection -> {
            try (PreparedStatement ps = prepareStatement(connection::prepareStatement, preparedQuery, true, false)) {
                preparedQuery.bindParameters(new JdbcParameterBinder(connection, ps, preparedQuery));
                int result = ps.executeUpdate();
                if (QUERY_LOG.isTraceEnabled()) {
                    QUERY_LOG.trace("Update operation updated {} records", result);
                }
                if (preparedQuery.isOptimisticLock()) {
                    checkOptimisticLocking(1, result);
                }
                return Optional.of(result);
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, preparedQuery.getDialect(), sqlException -> new DataAccessException("Error executing SQL UPDATE: " + sqlException.getMessage(), sqlException));
            }
        }, preparedQuery.getAnnotationMetadata());
    }

    @Override
    public <R> List<R> execute(PreparedQuery<?, R> pq) {
        SqlPreparedQuery<?, R> preparedQuery = getSqlPreparedQuery(pq);
        return executeWrite(connection -> {
            try {
                if (preparedQuery.isProcedure()) {
                    return callProcedure(connection, preparedQuery);
                } else {
                    return findAll(connection, preparedQuery, false);
                }
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, preparedQuery.getDialect(), sqlException -> new DataAccessException("Error executing SQL UPDATE: " + sqlException.getMessage(), sqlException));
            }
        }, preparedQuery.getAnnotationMetadata());
    }

    private <R> List<R> callProcedure(Connection connection, SqlPreparedQuery<?, R> preparedQuery) throws SQLException {
        if (QUERY_LOG.isDebugEnabled()) {
            QUERY_LOG.debug("Executing Query: {}", preparedQuery.getQuery());
        }
        try (CallableStatement callableStatement = logSqlId(connection.prepareCall(preparedQuery.getQuery()), preparedQuery.getDialect())) {
            preparedQuery.bindParameters(new JdbcParameterBinder(connection, callableStatement, preparedQuery));
            if (!preparedQuery.getResultArgument().isVoid()) {
                DataType resultDataType = preparedQuery.getResultDataType();
                int sqlType = JdbcQueryStatement.findSqlType(resultDataType,
                    SqlDialectOptions.of(preparedQuery.getDialect(), preparedQuery.getDialectVersion()));
                int outIndex = preparedQuery.getQueryBindings().size() + 1;
                callableStatement.registerOutParameter(outIndex, sqlType);
            }
            callableStatement.execute();
            if (preparedQuery.getResultArgument().isVoid()) {
                return List.of();
            }
            int outIndex = preparedQuery.getQueryBindings().size() + 1;
            List<R> result = new ArrayList<>();
            result.add(
                (R) columnIndexCallableResultReader.readDynamic(
                    callableStatement,
                    outIndex,
                    preparedQuery.getResultDataType()
                )
            );
            return result;
        }
    }

    private Integer sum(Stream<Integer> stream) {
        return stream.mapToInt(i -> i).sum();
    }

    @Override
    public <T> Optional<Number> deleteAll(@NonNull DeleteBatchOperation<T> operation) {
        return Optional.ofNullable(executeWrite(connection -> {
            SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            RuntimePersistentEntity<T> persistentEntity = storedQuery.getPersistentEntity();
            if (isSupportsBatchDelete(persistentEntity, storedQuery.getDialect())) {
                JdbcEntitiesOperations<T> op = new JdbcEntitiesOperations<>(ctx, persistentEntity, operation, storedQuery);
                op.delete();
                return op.rowsUpdated;
            }
            return sum(
                operation.split().stream()
                    .map(deleteOp -> {
                        JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, persistentEntity, deleteOp.getEntity(), storedQuery);
                        op.delete();
                        return op.rowsUpdated;
                    })
            );
        }, operation.getAnnotationMetadata()));
    }

    @Override
    public <T> int delete(@NonNull DeleteOperation<T> operation) {
        return executeWrite(connection -> {
            SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, storedQuery.getPersistentEntity(), operation.getEntity(), storedQuery);
            op.delete();
            return op;
        }, operation.getAnnotationMetadata()).rowsUpdated;
    }

    @Override
    public <E, R> R deleteReturning(DeleteReturningOperation<E, R> operation) {
        return executeWrite(connection -> {
            SqlStoredQuery<E, R> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            JdbcEntityOperations<E> op = new JdbcEntityOperations<>(ctx, storedQuery.getPersistentEntity(), operation.getEntity(), storedQuery);
            op.delete();
            return (R) op.getEntity();
        }, operation.getAnnotationMetadata());
    }

    @Override
    public <E, R> List<R> deleteAllReturning(DeleteReturningBatchOperation<E, R> operation) {
        return executeWrite(connection -> {
            SqlStoredQuery<E, R> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            RuntimePersistentEntity<E> persistentEntity = storedQuery.getPersistentEntity();
            // DELETE_RETURNING must use the returning path so returned rows are mapped; Oracle also requires OUT parameters.
            if (storedQuery.getOperationType() != StoredQuery.OperationType.DELETE_RETURNING
                    && isSupportsBatchDelete(persistentEntity, storedQuery.getDialect())) {
                JdbcEntitiesOperations<E> op = new JdbcEntitiesOperations<>(ctx, persistentEntity, operation, storedQuery);
                op.delete();
                return (List<R>) op.getEntities();
            }
            return (List<R>) operation.split().stream()
                    .map(deleteOp -> {
                        JdbcEntityOperations<E> op = new JdbcEntityOperations<>(ctx, persistentEntity, deleteOp.getEntity(), storedQuery);
                        op.delete();
                        return op.getEntity();
                    }).toList();
        }, operation.getAnnotationMetadata());
    }

    @NonNull
    @Override
    public <T> T update(@NonNull UpdateOperation<T> operation) {
        return executeWrite(connection -> {
            SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            boolean upsert = isUpsertOperation(storedQuery);
            JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, storedQuery, storedQuery.getPersistentEntity(),
                operation.getEntity(), upsert);
            if (upsert) {
                op.upsert();
            } else {
                op.update();
            }
            return op.getEntity();
        }, operation.getAnnotationMetadata());
    }

    @NonNull
    @Override
    public <T> Iterable<T> updateAll(@NonNull UpdateBatchOperation<T> operation) {
        return executeWrite(connection -> {
            final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            final RuntimePersistentEntity<T> persistentEntity = storedQuery.getPersistentEntity();
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            boolean upsert = isUpsertOperation(storedQuery);
            if (!isSupportsBatchUpdate(persistentEntity, storedQuery)) {
                return operation.split()
                    .stream()
                    .map(updateOp -> {
                        JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, storedQuery, persistentEntity, updateOp.getEntity(), upsert);
                        if (upsert) {
                            op.upsert();
                        } else {
                            op.update();
                        }
                        return op.getEntity();
                    })
                    .toList();
            }
            JdbcEntitiesOperations<T> op = new JdbcEntitiesOperations<>(ctx, persistentEntity, operation, storedQuery, upsert);
            if (upsert) {
                op.upsert();
            } else {
                op.update();
            }
            return op.getEntities();
        }, operation.getAnnotationMetadata());
    }

    @NonNull
    @Override
    public <T> T persist(@NonNull InsertOperation<T> operation) {
        return executeWrite(connection -> {
            final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, storedQuery, storedQuery.getPersistentEntity(), operation.getEntity(), true);
            op.persist();
            return op;
        }, operation.getAnnotationMetadata()).getEntity();
    }

    @Nullable
    @Override
    public <T> T findOne(@NonNull Class<T> type, @NonNull Object id) {
        throw new UnsupportedOperationException("The findOne method by ID is not supported. Execute the SQL query directly");
    }

    @NonNull
    @Override
    public <T> Iterable<T> findAll(@NonNull PagedQuery<T> query) {
        return findPage(query).getContent();
    }

    @Override
    public <T> long count(PagedQuery<T> pagedQuery) {
        throw new UnsupportedOperationException("The count method without an explicit query is not supported. Use findAll(PreparedQuery) instead");
    }

    @NonNull
    @Override
    public <T> Stream<T> findStream(@NonNull PagedQuery<T> query) {
        throw new UnsupportedOperationException("The findStream method without an explicit query is not supported. Use findStream(PreparedQuery) instead");
    }

    @Override
    public <R> Page<R> findPage(@NonNull PagedQuery<R> query) {
        if (query instanceof PreparedQuery<?, ?> pq) {
            PreparedQuery<R, R> preparedQuery = (PreparedQuery<R, R>) pq;
            Pageable pageable = preparedQuery.getPageable();
            List<R> results = findAll(preparedQuery);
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
        }
        throw new UnsupportedOperationException("The findPage method without an explicit query is not supported. Use findAll(PreparedQuery) instead");
    }

    @Override
    @NonNull
    public <T> Iterable<T> persistAll(@NonNull InsertBatchOperation<T> operation) {
        return executeWrite(connection -> {
            final SqlStoredQuery<T, ?> storedQuery = getSqlStoredQuery(operation.getStoredQuery());
            final RuntimePersistentEntity<T> persistentEntity = storedQuery.getPersistentEntity();
            JdbcOperationContext ctx = createContext(operation, connection, storedQuery);
            boolean requiresGeneratedKeys = SqlBatchSupport.requiresBatchGeneratedKeys(persistentEntity, operation);
            JdbcBatchInsertMode batchInsertMode = resolveBatchInsertMode(ctx, persistentEntity, storedQuery, requiresGeneratedKeys);
            if (!batchInsertMode.isBatch()) {
                // The per-row fallback can always read generated keys back
                return operation.split().stream()
                    .map(persistOp -> {
                        JdbcEntityOperations<T> op = new JdbcEntityOperations<>(ctx, storedQuery, persistentEntity, persistOp.getEntity(), true);
                        op.persist();
                        return op.getEntity();
                    })
                    .toList();
            } else {
                JdbcEntitiesOperations<T> op = new JdbcEntitiesOperations<>(ctx, persistentEntity, operation, storedQuery, true, batchInsertMode.isReadGeneratedKeys());
                op.persist();
                return op.getEntities();
            }

        }, operation.getAnnotationMetadata());
    }

    private <I> I executeRead(Function<Connection, I> fn, AnnotationMetadata annotationMetadata) {
        if (!jdbcConfiguration.isAllowConnectionPerOperation() && connectionOperations.findConnectionStatus().isEmpty()) {
            throw connectionNotFoundAndNewNotAllowed();
        }
        ConnectionDefinition definition = jdbcConfiguration.isReadOnlyConnectionPerOperation() ? ConnectionDefinition.READ_ONLY : ConnectionDefinition.DEFAULT;
        return connectionOperations.execute(definition.withAnnotationMetadata(annotationMetadata), status -> {
            Connection connection = status.getConnection();
            applySchema(connection);
            return fn.apply(connection);
        });
    }

    private <I> I executeWrite(Function<Connection, I> fn, AnnotationMetadata annotationMetadata) {
        if (!jdbcConfiguration.isAllowConnectionPerOperation() && connectionOperations.findConnectionStatus().isEmpty()) {
            throw connectionNotFoundAndNewNotAllowed();
        }
        return connectionOperations.execute(ConnectionDefinition.DEFAULT.withAnnotationMetadata(annotationMetadata), status -> {
            Connection connection = status.getConnection();
            applySchema(connection);
            return fn.apply(connection);
        });
    }

    private DataAccessException connectionNotFoundAndNewNotAllowed() {
        return new DataAccessException("Connection is required for this operation. Annotate with @" + Connectable.class + ", @Transactional or enable `isAllowConnectionPerOperation`.");
    }

    @Override
    @PreDestroy
    public void close() {
        executorServiceResolver.close();
    }

    private void applySchema(Connection connection) {
        if (schemaTenantResolver != null) {
            String schema = schemaTenantResolver.resolveTenantSchemaName();
            if (schema != null) {
                restoreSchemaBeforeClose(connection);
                schemaHandler.useSchema(connection, jdbcConfiguration.getDialect(), schema);
            }
        }
    }

    /**
     * Switches the connection back to the schema it used before the schema of a tenant when it is closed
     * (returned to the pool), so that a later use of the connection without a tenant doesn't run in the schema of the tenant.
     *
     * @param connection The connection that is switched to the schema of a tenant
     */
    private void restoreSchemaBeforeClose(Connection connection) {
        ConnectionStatus<Connection> owner = findConnectionOwner(connection);
        if (owner == null || !schemaRestoringConnections.add(owner)) {
            // Not opened in a connection scope, or already restored when the connection is closed
            return;
        }
        Dialect dialect = jdbcConfiguration.getDialect();
        String previousSchemaSetting;
        try {
            previousSchemaSetting = schemaHandler.readSchemaSetting(connection, dialect);
        } catch (RuntimeException e) {
            schemaRestoringConnections.remove(owner);
            throw e;
        }
        owner.registerSynchronization(new ConnectionSynchronization() {
            @Override
            public void beforeClosed() {
                schemaRestoringConnections.remove(owner);
                if (previousSchemaSetting != null) {
                    schemaHandler.restoreSchemaSetting(connection, dialect, previousSchemaSetting);
                }
            }
        });
    }

    /**
     * Finds the status of the scope that opened the connection. Every scope that reuses a connection gets the
     * same connection instance from the status it reuses, so the connection is compared by identity: an
     * equal connection of another scope is another checkout, which is closed by another scope.
     *
     * @param connection The connection
     * @return The status of the scope that opened the connection and closes it, or {@code null} if none was found
     */
    @SuppressWarnings({"unchecked", "ReferenceEquality"})
    private static @Nullable ConnectionStatus<Connection> findConnectionOwner(Connection connection) {
        return PropagatedContext.getOrEmpty().findAll(ConnectionStatus.class)
            .filter(status -> status.isNew() && status.getConnection() == connection)
            .map(status -> (ConnectionStatus<Connection>) status)
            .findFirst()
            .orElse(null);
    }

    @NonNull
    @Override
    public DataSource getDataSource() {
        return dataSource;
    }

    @NonNull
    @Override
    public Connection getConnection() {
        Connection connection = connectionOperations.getConnectionStatus().getConnection();
        applySchema(connection);
        return connection;
    }

    @NonNull
    private ConnectionContext getConnectionCtx() {
        boolean needsToCloseConnection;
        Connection connection;
        if (!jdbcConfiguration.isAllowConnectionPerOperation() || transactionOperations.hasConnection()) {
            connection = transactionOperations.getConnection();
            needsToCloseConnection = false;
        } else {
            connection = connectionOperations.getConnectionStatus().getConnection();
            needsToCloseConnection = true;
        }
        applySchema(connection);
        return new ConnectionContext(connection, needsToCloseConnection);
    }

    @NonNull
    @Override
    public <R> R execute(@NonNull ConnectionCallback<R> callback) {
        return executeWrite(connection -> {
            try {
                return callback.call(connection);
            } catch (SQLException e) {
                throw new DataAccessException("Error executing SQL Callback: " + e.getMessage(), e);
            }
        }, AnnotationMetadata.EMPTY_METADATA);
    }

    @NonNull
    @Override
    public <R> R prepareStatement(@NonNull String sql, @NonNull PreparedStatementCallback<R> callback) {
        ArgumentUtils.requireNonNull("sql", sql);
        ArgumentUtils.requireNonNull("callback", callback);
        if (QUERY_LOG.isDebugEnabled()) {
            QUERY_LOG.debug("Executing Query: {}", sql);
        }
        ConnectionContext connectionCtx = getConnectionCtx();
        try {
            R result = null;
            try {
                PreparedStatement ps = logSqlId(connectionCtx.connection.prepareStatement(sql), jdbcConfiguration.getDialect());
                try {
                    result = callback.call(ps);
                    return result;
                } finally {
                    if (!(result instanceof AutoCloseable)) {
                        ps.close();
                    }
                }
            } finally {
                if (!(result instanceof AutoCloseable) && connectionCtx.needsToBeClosed) {
                    connectionCtx.connection.close();
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Error preparing SQL statement: " + e.getMessage(), e);
        }
    }

    @NonNull
    @Override
    public <T> Stream<T> entityStream(@NonNull ResultSet resultSet, @NonNull Class<T> rootEntity) {
        return entityStream(resultSet, null, rootEntity);
    }

    @NonNull
    @Override
    public <E> E readEntity(@NonNull String prefix, @NonNull ResultSet resultSet, @NonNull Class<E> type) throws DataAccessException {
        return new SqlResultEntityTypeMapper<>(
            prefix,
            getEntity(type),
            columnNameResultSetReader,
            jsonMapper != null ? () -> jsonMapper : null,
            conversionService,
            getConversionContextFactory()).map(resultSet, type);
    }

    @NonNull
    @Override
    public <E, D> D readDTO(@NonNull String prefix, @NonNull ResultSet resultSet, @NonNull Class<E> rootEntity, @NonNull Class<D> dtoType) throws DataAccessException {
        return new DTOMapper<E, ResultSet, D>(
            getEntity(rootEntity),
            columnNameResultSetReader,
            jsonMapper != null ? () -> jsonMapper : null,
            conversionService).map(resultSet, dtoType);
    }

    @NonNull
    @Override
    public <T> Stream<T> entityStream(@NonNull ResultSet resultSet, @Nullable String prefix, @NonNull Class<T> rootEntity) {
        ArgumentUtils.requireNonNull("resultSet", resultSet);
        ArgumentUtils.requireNonNull("rootEntity", rootEntity);
        TypeMapper<ResultSet, T> mapper = new SqlResultEntityTypeMapper<>(prefix, getEntity(rootEntity), columnNameResultSetReader,
            jsonMapper != null ? () -> jsonMapper : null, conversionService, getConversionContextFactory());
        Iterable<T> iterable = () -> new Iterator<>() {
            boolean fetched = false;
            boolean end = false;

            @Override
            public boolean hasNext() {
                if (fetched) {
                    return true;
                }
                if (end) {
                    return false;
                }
                try {
                    if (resultSet.next()) {
                        fetched = true;
                    } else {
                        end = true;
                    }
                } catch (SQLException e) {
                    throw new DataAccessException("Error retrieving next JDBC result: " + e.getMessage(), e);
                }
                return !end;
            }

            @Override
            @Nullable
            public T next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                fetched = false;
                return mapper.map(resultSet, rootEntity);
            }
        };
        return StreamSupport.stream(iterable.spliterator(), false);
    }

    /**
     * Maps SQL exception, used in context of update but could be used elsewhere.
     * It will return custom {@DataAccessException} based on the {@link SQLException} or null
     * if it cannot be mapped to the custom {@link DataAccessException}.
     *
     * @param sqlException the SQL exception
     * @param dialect the SQL dialect
     * @return custom {@link DataAccessException} exception based on {@link SQLException} that was thrown or null
     * if exception is not mappable to {@link DataAccessException} in given dialect {@link SqlExceptionMapper}
     */
    @Nullable
    private DataAccessException mapSqlException(SQLException sqlException, Dialect dialect) {
        List<SqlExceptionMapper> dialectSqlExceptionMapperList = sqlExceptionMappers.getOrDefault(dialect, List.of());
        for (SqlExceptionMapper dialectSqlExceptionMapper : dialectSqlExceptionMapperList) {
            DataAccessException dataAccessException = dialectSqlExceptionMapper.mapSqlException(sqlException);
            if (dataAccessException != null) {
                return dataAccessException;
            }
        }
        return null;
    }

    private ResultConsumer.@NonNull Context<ResultSet> newMappingContext(ResultSet rs) {
        return new ResultConsumer.Context<>() {
            @Override
            public ResultSet getResultSet() {
                return rs;
            }

            @Override
            public ResultReader<ResultSet, String> getResultReader() {
                return columnNameResultSetReader;
            }

            @NonNull
            @Override
            public <E> E readEntity(String prefix, Class<E> type) throws DataAccessException {
                RuntimePersistentEntity<E> entity = getEntity(type);
                SqlResultEntityTypeMapper<ResultSet, E> mapper = new SqlResultEntityTypeMapper<>(
                        prefix,
                        entity,
                        columnNameResultSetReader,
                        jsonMapper != null ? () -> jsonMapper : null,
                        conversionService,
                        getConversionContextFactory());
                return mapper.map(rs, type);
            }

            @NonNull
            @Override
            public <E, D> D readDTO(@NonNull String prefix, @NonNull Class<E> rootEntity, @NonNull Class<D> dtoType) throws DataAccessException {
                RuntimePersistentEntity<E> entity = getEntity(rootEntity);
                TypeMapper<ResultSet, D> introspectedDataMapper = new DTOMapper<>(
                        entity,
                        columnNameResultSetReader,
                        jsonMapper != null ? () -> jsonMapper : null,
                        conversionService);
                D dto = introspectedDataMapper.map(rs, dtoType);
                if (dto == null) {
                    throw new DataAccessException("Error reading DTO: " + dtoType.getName());
                }
                return dto;
            }
        };
    }

    private <T> JdbcOperationContext createContext(EntityOperation<T> operation, Connection connection, SqlStoredQuery<T, ?> storedQuery) {
        return new JdbcOperationContext(operation.getAnnotationMetadata(), operation.getInvocationContext(), operation.getRepositoryType(), storedQuery.getDialect(), connection);
    }

    /**
     * Gets the generated id on record insert.
     *
     * @param generatedKeysResultSet the generated keys result set
     * @param identity               the identity persistent field
     * @param dialect                the SQL dialect
     * @return the generated id
     */
    private Object getGeneratedIdentity(@NonNull ResultSet generatedKeysResultSet, RuntimePersistentProperty<?> identity, Dialect dialect) {
        if (dialect == Dialect.POSTGRES) {
            // Postgres returns all fields, not just id, so we need to access generated id by the name
            return Objects.requireNonNull(columnNameResultSetReader.readDynamic(generatedKeysResultSet, identity.getPersistedName(), identity.getDataType()));
        }
        return Objects.requireNonNull(columnIndexResultSetReader.readDynamic(generatedKeysResultSet, 1, identity.getDataType()));
    }

    private static boolean isReturningOperation(SqlStoredQuery<?, ?> storedQuery) {
        StoredQuery.OperationType operationType = storedQuery.getOperationType();
        return operationType == StoredQuery.OperationType.INSERT_RETURNING
            || operationType == StoredQuery.OperationType.UPDATE_RETURNING
            || operationType == StoredQuery.OperationType.DELETE_RETURNING;
    }

    private boolean isUpsertOperation(SqlStoredQuery<?, ?> storedQuery) {
        return storedQuery.getOperationType() == StoredQuery.OperationType.UPSERT;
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

    private <T> int bindUpsertParameters(JdbcOperationContext ctx,
                                         PreparedStatement statement,
                                         JdbcUpsertReturningExecutor.Entity<T> executionEntity) {
        SqlStoredQuery<T, ?> storedQuery = executionEntity.storedQuery();
        JdbcParameterBinder parameterBinder = new JdbcParameterBinder(ctx.connection, statement, storedQuery);
        storedQuery.bindParameters(
            parameterBinder,
            ctx.invocationContext,
            executionEntity.entity(),
            executionEntity.previousValues()
        );
        return parameterBinder.currentIndex() - 1;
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

    /**
     * Handles {@link SQLException} first trying to map it to {@link DataAccessException} using {@link SqlExceptionMapper}.
     * If mapped exception is not {@link DataAccessException} then returns {@link DataAccessException} using provided fallbackMapper.
     *
     * @param sqlException      The SQL exception that was thrown
     * @param dialect           The dialect
     * @param fallbackMapper    The fallback mapper that returns {@link DataAccessException} if {@link SQLException} was not mapped to {@link DataAccessException}
     * @return DataAccessException
     */
    private DataAccessException sqlExceptionToDataAccessException(SQLException sqlException, Dialect dialect, Function<SQLException, DataAccessException> fallbackMapper) {
        DataAccessException dataAccessException = mapSqlException(sqlException, dialect);
        if (dataAccessException != null) {
            return dataAccessException;
        }
        if (JdbcExceptionUtils.isUniqueConstraintViolation(sqlException)) {
            return new EntityExistsException("Entity already exists: " + sqlException.getMessage(), sqlException);
        }
        if (JdbcExceptionUtils.isIntegrityConstraintViolation(sqlException)) {
            return new DataIntegrityViolationException("Data integrity violation: " + sqlException.getMessage(), sqlException);
        }
        return fallbackMapper.apply(sqlException);
    }

    @Override
    public boolean isSupportsBatchInsert(JdbcOperationContext jdbcOperationContext, RuntimePersistentEntity<?> persistentEntity) {
        // Callers of the public capability query cannot tell whether generated keys are needed, so assume they are
        boolean requiresGeneratedKeys = persistentEntity.hasIdentity() && persistentEntity.getIdentity().isGenerated();
        return resolveBatchInsertMode(jdbcOperationContext, persistentEntity, requiresGeneratedKeys).isBatch();
    }

    private JdbcBatchInsertMode resolveBatchInsertMode(JdbcOperationContext ctx,
                                                       RuntimePersistentEntity<?> persistentEntity,
                                                       SqlStoredQuery<?, ?> storedQuery,
                                                       boolean requiresGeneratedKeys) {
        if (storedQuery.getOperationType() == StoredQuery.OperationType.INSERT_RETURNING
            // The generated id of a JSON view insert is an out parameter, which a batch cannot return
            || storedQuery.getDialect() == Dialect.ORACLE && isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
            return JdbcBatchInsertMode.FALLBACK;
        }
        return resolveBatchInsertMode(ctx, persistentEntity, requiresGeneratedKeys);
    }

    private JdbcBatchInsertMode resolveBatchInsertMode(JdbcOperationContext ctx,
                                                       RuntimePersistentEntity<?> persistentEntity,
                                                       boolean requiresGeneratedKeys) {
        // JDBC metadata is only needed for MySQL, where Micronaut Data distinguishes MySQL from MariaDB
        // and accounts for generated-key batch behavior, and for Oracle generated identities, which batch
        // only with a driver that returns the generated keys of a batch
        boolean needsMetadata = ctx.dialect == Dialect.MYSQL && persistentEntity.hasIdentity()
            || ctx.dialect == Dialect.ORACLE && persistentEntity.hasIdentity() && persistentEntity.getIdentity().isGenerated();
        JdbcBatchMetadata metadata = needsMetadata ? getJdbcBatchMetadata(ctx) : JdbcBatchMetadata.UNKNOWN;
        return SqlBatchSupport.resolveJdbcBatchInsertMode(persistentEntity, ctx.dialect, metadata, requiresGeneratedKeys);
    }

    private JdbcBatchMetadata getJdbcBatchMetadata(JdbcOperationContext ctx) {
        JdbcBatchMetadata metadata = cachedJdbcBatchMetadata.get();
        if (metadata == null) {
            metadata = resolveJdbcBatchMetadata(ctx);
            if (metadata == null) {
                // Not cached, so a connection that failed to report its metadata is retried later
                return JdbcBatchMetadata.UNKNOWN;
            }
            if (!cachedJdbcBatchMetadata.compareAndSet(null, metadata)) {
                metadata = Objects.requireNonNull(cachedJdbcBatchMetadata.get());
            }
        }
        return metadata;
    }

    @Nullable
    private JdbcBatchMetadata resolveJdbcBatchMetadata(JdbcOperationContext ctx) {
        try {
            DatabaseMetaData metaData = ctx.connection.getMetaData();
            return new JdbcBatchMetadata(
                metaData.getDatabaseProductName(),
                metaData.getDatabaseProductVersion(),
                metaData.getDriverName(),
                metaData.supportsBatchUpdates(),
                metaData.supportsGetGeneratedKeys(),
                metaData.getDriverMajorVersion()
            );
        } catch (SQLException e) {
            LOG.debug("Unable to read JDBC batch metadata; using unknown batch capabilities", e);
            return null;
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private RuntimePersistentEntity<?> resolveOracleReturningEntity(Class<?> type) {
        return getEntity((Class) type);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private RuntimePersistentEntity<?> resolveOracleReturningDtoPersistentEntity(AnnotationMetadata annotationMetadata,
                                                                                 RuntimePersistentEntity<?> persistentEntity,
                                                                                 RuntimePersistentEntity<?> resultPersistentEntity) {
        return resolveDtoPersistentEntity(annotationMetadata, (RuntimePersistentEntity) persistentEntity, (RuntimePersistentEntity) resultPersistentEntity);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object triggerOracleReturningPostLoad(RuntimePersistentEntity<?> loadedEntity,
                                                  Object entity,
                                                  AnnotationMetadata annotationMetadata) {
        if (loadedEntity.hasPostLoadEventListeners()) {
            return triggerPostLoad(entity, (RuntimePersistentEntity) loadedEntity, annotationMetadata);
        }
        return entity;
    }

    private java.util.function.Consumer<String> oracleReturningDebugLogger() {
        if (QUERY_LOG.isDebugEnabled()) {
            return message -> QUERY_LOG.debug(message);
        }
        return message -> {
        };
    }

    @SuppressWarnings("unchecked")
    private DataConversionService jdbcDataConversionService() {
        return conversionService;
    }

    private final class JdbcParameterBinder implements BindableParametersStoredQuery.Binder {

        private final SqlStoredQuery<?, ?> sqlStoredQuery;
        private final Connection connection;
        private final PreparedStatement ps;
        private int index = 1;

        private JdbcParameterBinder(Connection connection, PreparedStatement ps, SqlStoredQuery<?, ?> sqlStoredQuery) {
            this.connection = connection;
            this.ps = ps;
            this.sqlStoredQuery = sqlStoredQuery;
            // Binders are created for every metadata-aware statement, including queries with no parameters.
            // Keep target-version validation here to run it once per statement execution.
            validateTargetVersion(connection, sqlStoredQuery);
        }

        @Override
        public Object autoPopulateRuntimeProperty(RuntimePersistentProperty<?> persistentProperty, @Nullable Object previousValue) {
            return runtimeEntityRegistry.autoPopulateRuntimeProperty(persistentProperty, previousValue);
        }

        @Nullable
        @Override
        public Object convert(@Nullable Object value, @Nullable RuntimePersistentProperty<?> property) {
            if (property != null) {
                AttributeConverter<Object, Object> converter = property.getConverter();
                if (converter != null) {
                    return converter.convertToPersistedValue(value, createTypeConversionContext(property, property.getArgument()));
                }
            }
            return value;
        }

        @Nullable
        @Override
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
            Objects.requireNonNull(connection);
            if (property != null) {
                return new RuntimePersistentPropertyJdbcCC(connection, DatabaseType.from(sqlStoredQuery.getDialect()), property);
            }
            if (argument != null) {
                return new ArgumentJdbcCC(connection, DatabaseType.from(sqlStoredQuery.getDialect()), argument);
            }
            return new JdbcConversionContextImpl(connection, DatabaseType.from(sqlStoredQuery.getDialect()));
        }

        @Override
        public void bindOne(QueryParameterBinding binding, @Nullable Object value) {
            JsonDataType jsonDataType = JsonDataType.DEFAULT;
            DataType dataType = binding.getDataType();
            if (dataType == DataType.JSON) {
                jsonDataType = binding.getJsonDataType();
            }
            setStatementParameter(ps, index, dataType, jsonDataType, value, sqlStoredQuery);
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

        private void validateTargetVersion(Connection connection, SqlStoredQuery<?, ?> storedQuery) {
            if (!jdbcConfiguration.getDialectOptions().isValidateVersion()) {
                return;
            }
            String target = storedQuery.getDialectVersion();
            if (target == null) {
                return;
            }
            Dialect dialect = storedQuery.getDialect();
            NormalizedTargetVersion normalized = normalizeTargetVersion(dialect, target);
            String targetVersion = normalized.key().version();
            DialectTargetVersion targetVersionKey = normalized.key();
            // Only one caller validates a target version for this datasource. Other concurrent callers can proceed
            // without waiting because this diagnostic does not affect query execution.
            if (!checkedTargetVersions.add(targetVersionKey)) {
                return;
            }
            try {
                if (!normalized.valid()) {
                    LOG.warn("SQL target version {} for dialect {} is invalid. JDBC target-version diagnostics are disabled for this target.",
                        target, dialect);
                    return;
                }
                DatabaseVersion targetDatabaseVersion = parseTargetDatabaseVersion(targetVersion, targetVersionKey);
                if (targetDatabaseVersion == null) {
                    return;
                }
                Optional<DatabaseVersion> serverVersion = resolveDatabaseVersion(connection);
                if (serverVersion.isEmpty()) {
                    // Do not cache a failed metadata lookup. A later operation can retry the diagnostic.
                    checkedTargetVersions.remove(targetVersionKey);
                    return;
                }
                DatabaseVersion server = serverVersion.get();
                // JDBC only exposes server major/minor values. Do not infer a patch value of zero,
                // because a patch-only target version cannot be validated reliably from this metadata.
                boolean serverIsOlder = server.major() < targetDatabaseVersion.major()
                    || (server.major() == targetDatabaseVersion.major() && server.minor() < targetDatabaseVersion.minor());
                if (server.major() != targetDatabaseVersion.major() || serverIsOlder) {
                    LOG.warn("Database version {} reported by datasource '{}' does not match the SQL target version {} for dialect {}. Generated SQL may not be supported by the connected server.",
                        server, dataSourceName, targetVersion, dialect);
                }
            } catch (RuntimeException e) {
                checkedTargetVersions.remove(targetVersionKey);
                throw e;
            }
        }

        /**
         * Normalizes a target version, reusing the result for the same dialect and target as the previous statement.
         * Binders call this concurrently without locking: the holder is immutable, published through a volatile field
         * and used only after checking that it matches the dialect and target of this call, so a race can at most
         * normalize again. Checking each target once is left to {@code checkedTargetVersions}.
         */
        private NormalizedTargetVersion normalizeTargetVersion(Dialect dialect, String target) {
            NormalizedTargetVersion normalized = lastTargetVersion;
            if (normalized == null || normalized.dialect() != dialect || !normalized.target().equals(target)) {
                Optional<String> normalizedTarget = SqlDialectOptions.of(dialect, target).version();
                normalized = new NormalizedTargetVersion(dialect, target,
                    new DialectTargetVersion(dialect, normalizedTarget.orElse(target)), normalizedTarget.isPresent());
                lastTargetVersion = normalized;
            }
            return normalized;
        }

        @Nullable
        private DatabaseVersion parseTargetDatabaseVersion(String target, DialectTargetVersion targetVersionKey) {
            try {
                String[] targetParts = target.split("\\.", -1);
                return new DatabaseVersion(Integer.parseInt(targetParts[0]), Integer.parseInt(targetParts[1]));
            } catch (NumberFormatException ignored) {
                LOG.warn("SQL target version {} for dialect {} is invalid. JDBC target-version diagnostics are disabled for this target.",
                    target, targetVersionKey.dialect());
                return null;
            }
        }

        private Optional<DatabaseVersion> resolveDatabaseVersion(Connection connection) {
            try {
                return Optional.of(databaseVersion.get(() -> {
                    try {
                        DatabaseMetaData metadata = connection.getMetaData();
                        int major = metadata.getDatabaseMajorVersion();
                        int minor = metadata.getDatabaseMinorVersion();
                        if (major < 1 || minor < 0) {
                            throw new SQLException("JDBC metadata returned an invalid database version: " + major + "." + minor);
                        }
                        return new DatabaseVersion(major, minor);
                    } catch (SQLException e) {
                        throw new DatabaseVersionLookupException(e);
                    }
                }));
            } catch (DatabaseVersionLookupException e) {
                LOG.warn("Unable to read the JDBC database version for datasource '{}'. SQL target-version diagnostics will be retried.", dataSourceName, e.getCause());
                return Optional.empty();
            }
        }
    }

    private final class JdbcEntityOperations<T> extends AbstractSyncEntityOperations<JdbcOperationContext, T, SQLException> {

        private final SqlStoredQuery<T, ?> storedQuery;
        private int rowsUpdated;
        @Nullable
        private Map<QueryParameterBinding, Object> previousValues;

        private JdbcEntityOperations(JdbcOperationContext ctx, RuntimePersistentEntity<T> persistentEntity, T entity, SqlStoredQuery<T, ?> storedQuery) {
            this(ctx, storedQuery, persistentEntity, entity, false);
        }

        private JdbcEntityOperations(JdbcOperationContext ctx, SqlStoredQuery<T, ?> storedQuery, RuntimePersistentEntity<T> persistentEntity, T entity, boolean insert) {
            super(ctx,
                DefaultJdbcRepositoryOperations.this.cascadeOperations,
                entityEventRegistry, persistentEntity,
                DefaultJdbcRepositoryOperations.this.conversionService, entity, insert);
            this.storedQuery = storedQuery;
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            previousValues = storedQuery.collectAutoPopulatedPreviousValues(entity);
        }

        private PreparedStatement prepare(Connection connection, SqlStoredQuery<T, ?> storedQuery) throws SQLException {
            if (storedQuery instanceof SqlPreparedQuery<T, ?> sqlPreparedQuery) {
                sqlPreparedQuery.prepare(entity);
            }
            if (insert) {
                boolean readGeneratedId = shouldReadGeneratedId(storedQuery, hasGeneratedId);
                Dialect dialect = storedQuery.getDialect();
                if (readGeneratedId && (dialect == Dialect.ORACLE || dialect == Dialect.SQL_SERVER)) {
                    if (isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                        // This is being closed in try with resources from where it is being called
                        @SuppressWarnings({"java:S2095"})
                        CallableStatement callableStatement = logSqlId(connection.prepareCall(this.storedQuery.getQuery()), storedQuery.getDialect());
                        // Auto generated id by the database will be only numeric in this case
                        callableStatement.registerOutParameter(storedQuery.getQueryBindings().size() + 1, Types.NUMERIC);
                        return callableStatement;
                    }
                    return logSqlId(connection.prepareStatement(this.storedQuery.getQuery(), new String[]{persistentEntity.getIdentity().getPersistedName()}), storedQuery.getDialect());
                } else {
                    return logSqlId(connection.prepareStatement(this.storedQuery.getQuery(), readGeneratedId ? Statement.RETURN_GENERATED_KEYS : Statement.NO_GENERATED_KEYS), storedQuery.getDialect());
                }
            } else {
                return logSqlId(connection.prepareStatement(this.storedQuery.getQuery()), storedQuery.getDialect());
            }
        }

        @Override
        protected void execute() throws SQLException {
            if (QUERY_LOG.isDebugEnabled()) {
                QUERY_LOG.debug("Executing SQL query: {}", storedQuery.getQuery());
            }
            try {
                if (storedQuery.getOperationType() == StoredQuery.OperationType.INSERT_RETURNING
                    || storedQuery.getOperationType() == StoredQuery.OperationType.UPDATE_RETURNING
                    || storedQuery.getOperationType() == StoredQuery.OperationType.DELETE_RETURNING) {
                    executeReturning();
                } else if (isUpsertReturningOperation(storedQuery)) {
                    executeUpsertReturning();
                } else {
                    executeUpdate();
                }
                if (storedQuery.isOptimisticLock()) {
                    checkOptimisticLocking(1, rowsUpdated);
                }
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, ctx.dialect,
                    sqlException -> new DataAccessException("Error executing SQL: " + sqlException.getMessage(), sqlException));
            }
        }

        @Override
        protected void failed(Exception e, String operation) throws DataAccessException {
            if (e instanceof DataAccessException dataAccessException) {
                throw dataAccessException;
            }
            super.failed(e, operation);
        }

        private void executeUpsertReturning() throws SQLException {
            JdbcUpsertReturningExecutor executor = upsertReturningExecutors.get(storedQuery.getDialect());
            if (executor == null) {
                throw new DataAccessException("No upsert returning executor is available for dialect: " + storedQuery.getDialect());
            }
            RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();

            JdbcUpsertReturningExecutor.Result result = executor.execute(
                ctx.connection,
                List.of(new JdbcUpsertReturningExecutor.Entity<>(
                    entity,
                    previousValues,
                    prepareStoredQuery(storedQuery, entity)
                )),
                (statement, executionEntity) -> bindUpsertParameters(ctx, statement, executionEntity),
                resultSet -> getGeneratedIdentity(resultSet, identity, storedQuery.getDialect())
            );

            if (result.returnedIds().size() != 1) {
                throw new DataAccessException(
                    "Upsert returning produced " + result.returnedIds().size() + " generated IDs for a single entity: " + entity
                );
            }

            entity = updateEntityId(identity.getProperty(), entity, result.returnedIds().getFirst());
            rowsUpdated = result.rowsUpdated();
        }

        private void executeReturning() {
            // For Oracle, RETURNING is expressed via PL/SQL block with INTO placeholders.
            // Use CallableStatement and OUT parameter to capture the generated id and out field parameters.
            if (ctx.dialect == Dialect.ORACLE) {
                try (CallableStatement cs = logSqlId(ctx.connection.prepareCall(storedQuery.getQuery()), ctx.dialect)) {
                    JdbcParameterBinder parameterBinder = new JdbcParameterBinder(ctx.connection, cs, storedQuery);
                    storedQuery.bindParameters(parameterBinder,
                        ctx.invocationContext, entity, previousValues);
                    OracleReturningSupport.OutParameterContext outCtx = OracleReturningSupport.registerOutParameters(
                        cs,
                        storedQuery,
                        parameterBinder.currentIndex() - 1,
                        jdbcConfiguration.getDialect(),
                        oracleReturningDebugLogger()
                    );
                    rowsUpdated = cs.executeUpdate();
                    SqlResultEntityTypeMapper mapper = OracleReturningSupport.createEntityMapper(
                        persistentEntity,
                        outCtx,
                        columnIndexCallableResultReader,
                        jsonMapper,
                        jdbcDataConversionService(),
                        getConversionContextFactory()
                    );
                    entity = (T) mapper.readEntity(cs);

                    // Trigger post-load on the entity
                    entity = DefaultJdbcRepositoryOperations.this.triggerPostLoad(entity, persistentEntity, ctx.annotationMetadata);
                    return;
                } catch (SQLException e) {
                    throw sqlExceptionToDataAccessException(e, ctx.dialect,
                        sqlException -> new DataAccessException("Error executing Oracle SQL RETURNING: " + sqlException.getMessage(), sqlException));
                }
            }
            // Default path (e.g. Postgres) uses PreparedStatement and maps a result set
            try (PreparedStatement ps = logSqlId(ctx.connection.prepareStatement(storedQuery.getQuery()), ctx.dialect)) {
                storedQuery.bindParameters(new JdbcParameterBinder(ctx.connection, ps, storedQuery), ctx.invocationContext, entity, previousValues);
                List<T> result = (List<T>) findAll(storedQuery, ps);
                if (result.isEmpty()) {
                    throw new DataAccessException("Returning clause produced no results");
                }
                rowsUpdated = result.size();
                entity = result.iterator().next();
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, ctx.dialect,
                    sqlException -> new DataAccessException("Error executing SQL Query: " + sqlException.getMessage(), sqlException));
            }
        }

        private void executeUpdate() throws SQLException {
            try (PreparedStatement ps = prepare(ctx.connection, storedQuery)) {
                storedQuery.bindParameters(new JdbcParameterBinder(ctx.connection, ps, storedQuery), ctx.invocationContext, entity, previousValues);
                rowsUpdated = ps.executeUpdate();
                if (shouldReadGeneratedId(storedQuery, hasGeneratedId)) {
                    if (isJsonEntityGeneratedId(storedQuery, persistentEntity) && ps instanceof CallableStatement callableStatement) {
                        Object id = callableStatement.getObject(storedQuery.getQueryBindings().size() + 1);
                        BeanProperty<T, Object> property = persistentEntity.getIdentity().getProperty();
                        entity = updateEntityId(property, entity, id);
                    } else {
                        try (ResultSet generatedKeys = ps.getGeneratedKeys()) {
                            if (generatedKeys.next()) {
                                RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
                                Object id = getGeneratedIdentity(generatedKeys, identity, storedQuery.getDialect());
                                BeanProperty<T, Object> property = identity.getProperty();
                                entity = updateEntityId(property, entity, id);
                            } else if (!isUpsertOperation(storedQuery)) {
                                throw new DataAccessException("Failed to generate ID for entity: " + entity);
                            }
                        }
                    }
                }
            }
        }
    }

    private final class JdbcEntitiesOperations<T> extends AbstractSyncEntitiesOperations<JdbcOperationContext, T, SQLException> {

        private final SqlStoredQuery<T, ?> storedQuery;
        private final boolean readGeneratedKeys;
        private int rowsUpdated;

        private JdbcEntitiesOperations(JdbcOperationContext ctx, RuntimePersistentEntity<T> persistentEntity, Iterable<T> entities, SqlStoredQuery<T, ?> storedQuery) {
            this(ctx, persistentEntity, entities, storedQuery, false);
        }

        private JdbcEntitiesOperations(JdbcOperationContext ctx, RuntimePersistentEntity<T> persistentEntity, Iterable<T> entities, SqlStoredQuery<T, ?> storedQuery, boolean insert) {
            this(ctx, persistentEntity, entities, storedQuery, insert, true);
        }

        /**
         * @param readGeneratedKeys Whether generated keys can be read back from the batch. Only the
         *                          MySQL dialect can disable it, when the driver cannot reliably
         *                          return the generated keys of a batch and the caller does not need them.
         */
        private JdbcEntitiesOperations(JdbcOperationContext ctx,
                                       RuntimePersistentEntity<T> persistentEntity,
                                       Iterable<T> entities,
                                       SqlStoredQuery<T, ?> storedQuery,
                                       boolean insert,
                                       boolean readGeneratedKeys) {
            super(ctx,
                DefaultJdbcRepositoryOperations.this.cascadeOperations,
                DefaultJdbcRepositoryOperations.this.conversionService,
                entityEventRegistry, persistentEntity, entities, insert);
            this.storedQuery = storedQuery;
            this.readGeneratedKeys = readGeneratedKeys && insert && persistentEntity.hasIdentity() && persistentEntity.getIdentity().isGenerated();
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            for (Data d : entities) {
                if (d.vetoed) {
                    continue;
                }
                d.previousValues = storedQuery.collectAutoPopulatedPreviousValues(d.entity);
            }
        }

        private PreparedStatement prepare(Connection connection) throws SQLException {
            if (insert) {
                boolean readGeneratedId = shouldReadGeneratedId(storedQuery, readGeneratedKeys);
                Dialect dialect = storedQuery.getDialect();
                if (readGeneratedId && (dialect == Dialect.ORACLE || dialect == Dialect.SQL_SERVER)) {
                    if (isJsonEntityGeneratedId(storedQuery, persistentEntity)) {
                        // This is being closed in try with resources from where it is being called
                        @SuppressWarnings({"java:S2095"})
                        CallableStatement callableStatement = logSqlId(connection.prepareCall(this.storedQuery.getQuery()), storedQuery.getDialect());
                        // expected auto generated value in insert will be numeric
                        callableStatement.registerOutParameter(storedQuery.getQueryBindings().size() + 1, Types.NUMERIC);
                        return callableStatement;
                    }
                    return logSqlId(connection.prepareStatement(storedQuery.getQuery(), new String[]{persistentEntity.getIdentity().getPersistedName()}), storedQuery.getDialect());
                } else {
                    return logSqlId(connection.prepareStatement(storedQuery.getQuery(), readGeneratedId ? Statement.RETURN_GENERATED_KEYS : Statement.NO_GENERATED_KEYS), storedQuery.getDialect());
                }
            } else {
                return logSqlId(connection.prepareStatement(storedQuery.getQuery()), storedQuery.getDialect());
            }
        }

        private void setParameters(PreparedStatement stmt, SqlStoredQuery<T, ?> storedQuery) throws SQLException {
            for (Data d : entities) {
                if (d.vetoed) {
                    continue;
                }
                storedQuery.bindParameters(new JdbcParameterBinder(ctx.connection, stmt, storedQuery), ctx.invocationContext, d.entity, d.previousValues);
                stmt.addBatch();
            }
        }

        @Override
        protected void execute() {
            if (QUERY_LOG.isDebugEnabled()) {
                QUERY_LOG.debug("Executing SQL query: {}", storedQuery.getQuery());
            }
            if (storedQuery.getOperationType() == StoredQuery.OperationType.INSERT_RETURNING
                || storedQuery.getOperationType() == StoredQuery.OperationType.UPDATE_RETURNING) {
                throw new IllegalStateException("Batch operations don't support returning operations");
            }
            if (isUpsertReturningOperation(storedQuery)) {
                executeUpsertReturning();
                return;
            }
            try (PreparedStatement ps = prepare(ctx.connection)) {
                setParameters(ps, storedQuery);
                int[] counts = ps.executeBatch();
                boolean unknownCount = false;
                rowsUpdated = 0;
                for (int count : counts) {
                    if (count == Statement.EXECUTE_FAILED) {
                        throw new DataAccessException("Error executing batch SQL: the driver reported a failed statement");
                    }
                    if (count == Statement.SUCCESS_NO_INFO) {
                        // The statement succeeded, but the driver doesn't say how many rows it affected
                        unknownCount = true;
                        rowsUpdated++;
                    } else {
                        rowsUpdated += count;
                    }
                }
                if (unknownCount && storedQuery.isOptimisticLock()) {
                    throw new OptimisticLockException("Cannot verify the affected row count of the batch: the JDBC driver didn't report the number of updated rows (Statement.SUCCESS_NO_INFO)");
                }
                if (shouldReadGeneratedId(storedQuery, readGeneratedKeys)) {
                    RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
                    int notVetoed = 0;
                    for (Data d : entities) {
                        if (!d.vetoed) {
                            notVetoed++;
                        }
                    }
                    List<Object> ids = new ArrayList<>(notVetoed);
                    try (ResultSet generatedKeys = ps.getGeneratedKeys()) {
                        Dialect dialect = storedQuery.getDialect();
                        while (generatedKeys.next()) {
                            ids.add(getGeneratedIdentity(generatedKeys, identity, dialect));
                        }
                    }
                    // The ids are matched to the entities by position, which a surplus id makes unreliable
                    if (ids.size() > notVetoed) {
                        throw new DataAccessException("Expected " + notVetoed + " generated IDs, one for each inserted entity, but the database returned " + ids.size());
                    }
                    Iterator<Object> iterator = ids.iterator();
                    for (Data d : entities) {
                        if (d.vetoed) {
                            continue;
                        }
                        if (!iterator.hasNext()) {
                            throw new DataAccessException("Failed to generate ID for entity: " + d.entity);
                        } else {
                            Object id = iterator.next();
                            d.entity = updateEntityId(identity.getProperty(), d.entity, id);
                        }
                    }
                }
                if (storedQuery.isOptimisticLock()) {
                    int expected = (int) entities.stream().filter(d -> !d.vetoed).count();
                    checkOptimisticLocking(expected, rowsUpdated);
                }
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, ctx.dialect, sqlException -> new DataAccessException("Error executing batch SQL UPDATE: " + sqlException.getMessage(), sqlException));
            }
        }

        private void executeUpsertReturning() {
            List<Data> notVetoedEntities = new ArrayList<>();
            List<JdbcUpsertReturningExecutor.Entity<T>> executionEntities = new ArrayList<>();

            for (Data data : entities) {
                if (!data.vetoed) {
                    notVetoedEntities.add(data);
                    executionEntities.add(new JdbcUpsertReturningExecutor.Entity<>(
                        data.entity,
                        data.previousValues,
                        prepareStoredQuery(storedQuery, data.entity)
                    ));
                }
            }

            if (notVetoedEntities.isEmpty()) {
                rowsUpdated = 0;
                return;
            }

            try {
                JdbcUpsertReturningExecutor executor = upsertReturningExecutors.get(storedQuery.getDialect());
                if (executor == null) {
                    throw new DataAccessException("No upsert returning executor is available for dialect: " + storedQuery.getDialect());
                }
                RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
                JdbcUpsertReturningExecutor.Result result = executor.execute(
                    ctx.connection,
                    executionEntities,
                    (statement, executionEntity) -> bindUpsertParameters(ctx, statement, executionEntity),
                    resultSet -> getGeneratedIdentity(resultSet, identity, storedQuery.getDialect())
                );

                if (result.returnedIds().size() != notVetoedEntities.size()) {
                    throw new DataAccessException(
                        "Upsert returning produced " + result.returnedIds().size() + " generated IDs for " + notVetoedEntities.size() + " entities"
                    );
                }

                for (int i = 0; i < notVetoedEntities.size(); i++) {
                    Data data = notVetoedEntities.get(i);
                    data.entity = updateEntityId(identity.getProperty(), data.entity, result.returnedIds().get(i));
                }
                rowsUpdated = result.rowsUpdated();
            } catch (SQLException e) {
                throw sqlExceptionToDataAccessException(e, ctx.dialect,
                    sqlException -> new DataAccessException(
                        "Error executing upsert statement: " + sqlException.getMessage(),
                        sqlException
                    )
                );
            }
        }

    }

    @SuppressWarnings("VisibilityModifier")
    protected static class JdbcOperationContext extends OperationContext {

        public final Connection connection;
        public final Dialect dialect;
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
        public JdbcOperationContext(AnnotationMetadata annotationMetadata, @Nullable InvocationContext<?, ?> invocationContext, Class<?> repositoryType, Dialect dialect, Connection connection) {
            super(annotationMetadata, repositoryType);
            this.dialect = dialect;
            this.connection = connection;
            this.invocationContext = invocationContext;
        }
    }

    private static final class RuntimePersistentPropertyJdbcCC extends JdbcConversionContextImpl implements RuntimePersistentPropertyConversionContext {

        private final RuntimePersistentProperty<?> property;

        public RuntimePersistentPropertyJdbcCC(Connection connection, DatabaseType databaseType, RuntimePersistentProperty<?> property) {
            super(ConversionContext.of(property.getArgument()), connection, databaseType);
            this.property = property;
        }

        @Override
        public RuntimePersistentProperty<?> getRuntimePersistentProperty() {
            return property;
        }
    }

    /**
     * Internal argument-based JDBC conversion context used by repository operations.
     *
     * <p>This type is exposed only to share the current {@link Connection}, database type, and
     * {@link Argument} metadata with converter infrastructure. It is not intended for user code.</p>
     */
    @Internal
    public static final class ArgumentJdbcCC extends JdbcConversionContextImpl implements ArgumentConversionContext<Object> {

        private final Argument argument;

        /**
         * @param connection the current JDBC connection
         * @param databaseType the canonical database type
         * @param argument the conversion argument metadata
         */
        public ArgumentJdbcCC(Connection connection, DatabaseType databaseType, Argument<?> argument) {
            super(ConversionContext.of(argument), connection, databaseType);
            this.argument = argument;
        }

        @Override
        public Argument<Object> getArgument() {
            return argument;
        }
    }

    static class JdbcConversionContextImpl extends AbstractConversionContext
        implements JdbcConversionContext {

        private final Connection connection;
        private final DatabaseType databaseType;

        public JdbcConversionContextImpl(Connection connection, DatabaseType databaseType) {
            this(ConversionContext.DEFAULT, connection, databaseType);
        }

        public JdbcConversionContextImpl(ConversionContext conversionContext, Connection connection, DatabaseType databaseType) {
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

    private record ConnectionContext(Connection connection, boolean needsToBeClosed) {
    }

    private record DatabaseVersion(int major, int minor) {
        @Override
        public String toString() {
            return major + "." + minor;
        }
    }

    private record DialectTargetVersion(Dialect dialect, String version) {
    }

    /**
     * A target version as configured and its normalized key.
     *
     * @param dialect The dialect
     * @param target  The target version as configured
     * @param key     The dialect with the normalized version, or the configured one when it is invalid
     * @param valid   Whether the configured version is valid
     */
    private record NormalizedTargetVersion(Dialect dialect, String target, DialectTargetVersion key, boolean valid) {
    }

    private static final class DatabaseVersionLookupException extends RuntimeException {
        private DatabaseVersionLookupException(SQLException cause) {
            super(cause);
        }
    }
}
