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
package io.micronaut.data.graph.runtime.operations;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.clhm.ConcurrentLinkedHashMap;
import io.micronaut.data.event.EntityEventListener;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.EntityExistsException;
import io.micronaut.data.exceptions.NonUniqueResultException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.graph.model.query.builder.GraphQueryBuilder;
import io.micronaut.data.graph.runtime.GraphEntityMapper;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.graph.runtime.GraphResult;
import io.micronaut.data.graph.runtime.GraphSession;
import io.micronaut.data.graph.runtime.GraphValueEncoderRegistrar;
import io.micronaut.data.graph.runtime.GraphValueEncoders;
import io.micronaut.data.graph.runtime.serde.GraphSerde;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.operations.async.AsyncCapableRepository;
import io.micronaut.data.operations.async.AsyncRepositoryOperations;
import io.micronaut.data.operations.reactive.ReactiveCapableRepository;
import io.micronaut.data.operations.reactive.ReactiveRepositoryOperations;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.event.DefaultEntityEventContext;
import io.micronaut.data.runtime.operations.ExecutorAsyncOperations;
import io.micronaut.data.runtime.operations.ExecutorReactiveOperations;
import io.micronaut.data.runtime.operations.internal.AbstractRepositoryOperations;
import io.micronaut.data.runtime.operations.internal.AbstractSyncEntitiesOperations;
import io.micronaut.data.runtime.operations.internal.AbstractSyncEntityOperations;
import io.micronaut.data.runtime.operations.internal.ExecutorServiceResolver;
import io.micronaut.data.runtime.operations.internal.OperationContext;
import io.micronaut.data.runtime.operations.internal.SyncCascadeOperations;
import io.micronaut.data.runtime.operations.internal.SynchronizedLazyValue;
import io.micronaut.data.runtime.operations.internal.query.DefaultBindableParametersPreparedQuery;
import io.micronaut.data.runtime.operations.internal.query.DefaultBindableParametersStoredQuery;
import io.micronaut.data.runtime.query.MethodContextAwareStoredQueryDecorator;
import io.micronaut.data.runtime.query.PreparedQueryDecorator;
import io.micronaut.data.annotation.Relation;
import org.jspecify.annotations.Nullable;

import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Repository operations shared by graph databases that speak Cypher. A database module implements how queries
 * run within the current connection or transaction, and how values are decoded.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
public abstract class AbstractGraphRepositoryOperations extends AbstractRepositoryOperations implements
    GraphRepositoryOperations,
    PreparedQueryDecorator,
    MethodContextAwareStoredQueryDecorator,
    AsyncCapableRepository,
    ReactiveCapableRepository,
    AutoCloseable {
    static final String RELATIONSHIP_TYPE = "Relationship type";
    private static final int EXISTING_ID_BATCH_SIZE = 1000;

    protected final GraphQueryBuilder queryBuilder;

    protected final GraphEntityMapper mapper;

    private final ExecutorServiceResolver executorServiceResolver;

    private final SynchronizedLazyValue<ExecutorAsyncOperations> asyncOperations = new SynchronizedLazyValue<>();

    private final SynchronizedLazyValue<ExecutorReactiveOperations> reactiveOperations = new SynchronizedLazyValue<>();

    /**
     * Generated queries by key. Writes of entities with schemaless properties generate a query per set
     * of property names, which callers control, so the cache evicts its least recently used entries.
     */
    private final ConcurrentLinkedHashMap<String, String> queryCache = new ConcurrentLinkedHashMap.Builder<String, String>()
        .maximumWeightedCapacity(GraphOperationsConfiguration.DEFAULT_QUERY_CACHE_SIZE)
        .build();

    private final GraphValueEncoders encoders = GraphValueEncoders.defaults();

    private final GraphQueryPreparer queryPreparer;

    private final GraphResultMapper resultMapper;

    private final SyncCascadeOperations<OperationContext> noCascade;

    /**
     * @param queryBuilder               The query builder of the dialect
     * @param dateTimeProvider           The date time provider
     * @param runtimeEntityRegistry      The entity registry
     * @param conversionService          The conversion service
     * @param attributeConverterRegistry The attribute converter registry
     * @param executorService            The executor for asynchronous and reactive operations
     * @param encoderRegistrars          The registrars of the encoders of the application
     * @param graphSerde                 Reads entities and DTOs with Micronaut Serialization
     */
    protected AbstractGraphRepositoryOperations(GraphQueryBuilder queryBuilder,
                                                DateTimeProvider<Object> dateTimeProvider,
                                                RuntimeEntityRegistry runtimeEntityRegistry,
                                                DataConversionService conversionService,
                                                AttributeConverterRegistry attributeConverterRegistry,
                                                @Nullable ExecutorService executorService,
                                                List<GraphValueEncoderRegistrar> encoderRegistrars,
                                                GraphSerde graphSerde) {
        // Entities compiled without the graph processor are checked when they are first used
        super(dateTimeProvider, GraphEntityRegistry.of(runtimeEntityRegistry), conversionService, attributeConverterRegistry);
        this.queryBuilder = queryBuilder;
        registerEncoders(encoders);
        for (GraphValueEncoderRegistrar registrar : encoderRegistrars) {
            registrar.register(encoders);
        }
        this.mapper = new GraphEntityMapper(this.runtimeEntityRegistry, conversionService, this::encodeValue, graphSerde,
            (entity, instance) -> triggerPostLoad(instance, entity, AnnotationMetadata.EMPTY_METADATA));
        this.queryPreparer = new GraphQueryPreparer(queryBuilder, this.mapper, this.runtimeEntityRegistry, attributeConverterRegistry);
        this.resultMapper = new GraphResultMapper(this.mapper, graphSerde, this::getEntity, this::triggerPostLoad);
        this.executorServiceResolver = new ExecutorServiceResolver(executorService);
        this.noCascade = new SyncCascadeOperations<>(conversionService, new RelationshipsWrittenByNode());
    }

    /**
     * Applies the limits configured under {@code micronaut.data.graph}.
     *
     * @param configuration The configuration
     */
    @Inject
    public void setConfiguration(GraphOperationsConfiguration configuration) {
        this.queryPreparer.setMaxPathDepth(configuration.getMaxPathDepth());
        this.queryCache.setCapacity(configuration.getQueryCacheSize());
    }

    /**
     * Runs work that only reads, within the current connection or a new one.
     *
     * @param annotationMetadata The annotation metadata of the operation
     * @param work               The work
     * @param <R>                The result type
     * @return The result
     */
    protected abstract <R> R read(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work);

    /**
     * Runs work that writes, within the current transaction or a new connection.
     *
     * @param annotationMetadata The annotation metadata of the operation
     * @param work               The work
     * @param <R>                The result type
     * @return The result
     */
    protected abstract <R> R write(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work);

    /**
     * Runs work that writes several statements, which must all apply or none: within the current transaction, or
     * in a transaction of its own that commits when the work returns and rolls back when it throws. A database
     * module whose statements auto-commit outside a transaction overrides this method to begin one; the default
     * runs the work like {@link #write(AnnotationMetadata, Function)}.
     *
     * @param annotationMetadata The annotation metadata of the operation
     * @param work               The work
     * @param <R>                The result type
     * @return The result
     * @since 5.3.0
     */
    protected <R> R writeInTransaction(AnnotationMetadata annotationMetadata, Function<GraphSession, R> work) {
        return write(annotationMetadata, work);
    }

    /**
     * Registers the encoders of the database, which replace or add to the defaults. Called once, while the operations
     * are constructed, before the encoders of the application are registered.
     *
     * @param encoders The encoders
     */
    protected void registerEncoders(GraphValueEncoders encoders) {
    }

    /**
     * Encodes a Java value into a value the database accepts as a parameter or property.
     *
     * @param value The value, never null
     * @return The encoded value
     */
    protected final Object encodeValue(Object value) {
        return Objects.requireNonNull(encoders.encode(value));
    }

    @Override
    public <E, R> PreparedQuery<E, R> decorate(PreparedQuery<E, R> preparedQuery) {
        return new DefaultBindableParametersPreparedQuery<>(preparedQuery);
    }

    @Override
    public <E, R> StoredQuery<E, R> decorate(MethodInvocationContext<?, ?> context, StoredQuery<E, R> storedQuery) {
        RuntimePersistentEntity<E> entity = runtimeEntityRegistry.getEntity(storedQuery.getRootEntity());
        return new DefaultBindableParametersStoredQuery<>(storedQuery, entity, conversionService);
    }

    @Override
    public AsyncRepositoryOperations async() {
        return executorAsync();
    }

    private ExecutorAsyncOperations executorAsync() {
        return asyncOperations.get(() -> new ExecutorAsyncOperations(this, executorServiceResolver.get()));
    }

    /**
     * The executor that runs asynchronous operations.
     *
     * @return The executor
     */
    protected Executor executor() {
        return executorServiceResolver.get();
    }

    @Override
    public ReactiveRepositoryOperations reactive() {
        return reactiveOperations.get(() -> new ExecutorReactiveOperations(executorAsync(), conversionService));
    }

    @Override
    public void close() {
        executorServiceResolver.close();
    }

    // Queries

    @Override
    public @Nullable <T> T findOne(Class<T> type, Object id) {
        RuntimePersistentEntity<T> entity = getEntity(type);
        String query = findByIdQuery(entity);
        Object encodedId = encodedId(entity, id);
        return read(entity.getAnnotationMetadata(), session -> {
            List<GraphRecord> records = session.run(query, Map.of(CypherQueryBuilder.ID_PARAMETER, encodedId)).records();
            if (records.isEmpty()) {
                return null;
            }
            return readEntity(entity, records.get(0), entity.getAnnotationMetadata());
        });
    }

    /**
     * Encodes the identifier to find an entity by.
     *
     * @param entity The entity
     * @param id     The identifier
     * @return The encoded identifier
     * @throws IllegalArgumentException if the entity has no identity or the identifier is null
     */
    final Object encodedId(RuntimePersistentEntity<?> entity, @Nullable Object id) {
        if (!entity.hasIdentity()) {
            throw new IllegalArgumentException("Cannot find [" + entity.getSimpleName() + "] by identifier: it has no @Id property");
        }
        Object encodedId = id == null ? null : mapper.writeValue(entity.getIdentity(), id);
        if (encodedId == null) {
            throw new IllegalArgumentException("Cannot find [" + entity.getSimpleName() + "] by a null identifier");
        }
        return encodedId;
    }

    @Override
    public @Nullable <T, R> R findOne(PreparedQuery<T, R> preparedQuery) {
        GraphQuery query = prepare(preparedQuery, true);
        return read(preparedQuery.getAnnotationMetadata(), session -> {
            List<GraphRecord> records = session.run(query.query(), query.parameters()).records();
            if (records.isEmpty()) {
                return null;
            }
            if (records.size() > 1 && !preparedQuery.getQueryLimit().isLimited()) {
                throw new NonUniqueResultException();
            }
            return mapRecord(preparedQuery, records.get(0));
        });
    }

    @Override
    public <T> boolean exists(PreparedQuery<T, Boolean> preparedQuery) {
        GraphQuery query = prepare(preparedQuery, false);
        return read(preparedQuery.getAnnotationMetadata(), session -> {
            List<GraphRecord> records = session.run(query.query(), query.parameters()).records();
            if (records.isEmpty()) {
                return false;
            }
            GraphRecord first = records.get(0);
            return first.size() == 0 || !(first.get(0) instanceof Boolean b) || b;
        });
    }

    @Override
    public <T> Iterable<T> findAll(PagedQuery<T> query) {
        RuntimePersistentEntity<T> entity = getEntity(query.getRootEntity());
        checkOffsetPageable(query.getPageable());
        StringBuilder cypher = new StringBuilder(queryBuilder.buildFindAllQuery(entity));
        appendSortAndLimit(cypher, entity, query.getSort(), query.getQueryLimit());
        return read(query.getAnnotationMetadata(), session -> session.run(cypher.toString(), Map.of()).records()
            .stream()
            .map(row -> readEntity(entity, row, query.getAnnotationMetadata()))
            .toList());
    }

    @Override
    public <T> long count(PagedQuery<T> pagedQuery) {
        RuntimePersistentEntity<T> entity = getEntity(pagedQuery.getRootEntity());
        String query = queryBuilder.buildCountAllQuery(entity);
        return read(pagedQuery.getAnnotationMetadata(), session -> {
            List<GraphRecord> records = session.run(query, Map.of()).records();
            return !records.isEmpty() && records.get(0).get(0) instanceof Number number ? number.longValue() : 0L;
        });
    }

    @Override
    public <T, R> Iterable<R> findAll(PreparedQuery<T, R> preparedQuery) {
        return findList(preparedQuery);
    }

    @Override
    public <R> List<R> execute(PreparedQuery<?, R> preparedQuery) {
        return findList(preparedQuery);
    }

    private <T, R> List<R> findList(PreparedQuery<T, R> preparedQuery) {
        GraphQuery query = prepare(preparedQuery, true);
        return read(preparedQuery.getAnnotationMetadata(), session -> {
            List<GraphRecord> records = session.run(query.query(), query.parameters()).records();
            List<R> results = new ArrayList<>(records.size());
            for (GraphRecord record : records) {
                R result = mapRecord(preparedQuery, record);
                if (result != null) {
                    results.add(result);
                }
            }
            return results;
        });
    }

    @Override
    public <T, R> Stream<R> findStream(PreparedQuery<T, R> preparedQuery) {
        return findList(preparedQuery).stream();
    }

    @Override
    public <T> Stream<T> findStream(PagedQuery<T> query) {
        List<T> list = new ArrayList<>();
        findAll(query).forEach(list::add);
        return list.stream();
    }

    @Override
    public <R> Page<R> findPage(PagedQuery<R> query) {
        if (query instanceof PreparedQuery<?, ?> preparedQuery) {
            // A finder with a Pageable: its own query reads the page, and the interceptor runs its count query
            @SuppressWarnings("unchecked")
            List<R> page = findList((PreparedQuery<Object, R>) preparedQuery);
            return Page.of(page, query.getPageable(), null);
        }
        RuntimePersistentEntity<R> entity = getEntity(query.getRootEntity());
        checkOffsetPageable(query.getPageable());
        StringBuilder cypher = new StringBuilder(queryBuilder.buildFindAllQuery(entity));
        appendSortAndLimit(cypher, entity, query.getSort(), query.getQueryLimit());
        Pageable pageable = query.getPageable();
        return read(query.getAnnotationMetadata(), session -> {
            List<R> content = session.run(cypher.toString(), Map.of()).records().stream()
                .map(row -> readEntity(entity, row, query.getAnnotationMetadata()))
                .toList();
            Long total = null;
            if (pageable.requestTotal()) {
                List<GraphRecord> records = session.run(queryBuilder.buildCountAllQuery(entity), Map.of()).records();
                total = !records.isEmpty() && records.get(0).get(0) instanceof Number number ? number.longValue() : 0L;
            }
            return Page.of(content, pageable, total);
        });
    }

    @Override
    public Optional<Number> executeUpdate(PreparedQuery<?, Number> preparedQuery) {
        GraphQuery query = prepare(preparedQuery, false);
        return Optional.of(write(preparedQuery.getAnnotationMetadata(), session -> updateCount(session.run(query.query(), query.parameters()))));
    }

    @Override
    public Optional<Number> executeDelete(PreparedQuery<?, Number> preparedQuery) {
        return executeUpdate(preparedQuery);
    }

    static Number updateCount(GraphResult result) {
        if (!result.records().isEmpty()) {
            GraphRecord first = result.records().get(0);
            if (first.size() > 0 && first.get(0) instanceof Number number) {
                return number;
            }
        }
        return Math.max(result.updateCount(), 0);
    }

    @Override
    public List<GraphRecord> executeQuery(String query, Map<String, Object> parameters) {
        Map<String, Object> encoded = encodeParameters(parameters);
        String statement = finishedQuery(query);
        return write(AnnotationMetadata.EMPTY_METADATA, session -> session.run(statement, encoded).records());
    }

    @Override
    public <T> List<T> executeQuery(String query, Map<String, Object> parameters, Class<T> type) {
        return mapRecords(executeQuery(query, parameters), type);
    }

    @Override
    public List<GraphRecord> executeReadQuery(String query, Map<String, Object> parameters) {
        Map<String, Object> encoded = encodeParameters(parameters);
        String statement = finishedQuery(query);
        return read(AnnotationMetadata.EMPTY_METADATA, session -> session.run(statement, encoded).records());
    }

    @Override
    public <T> List<T> executeReadQuery(String query, Map<String, Object> parameters, Class<T> type) {
        return mapRecords(executeReadQuery(query, parameters), type);
    }

    private <T> List<T> mapRecords(List<GraphRecord> records, Class<T> type) {
        List<T> results = new ArrayList<>(records.size());
        for (GraphRecord record : records) {
            results.add(type.cast(mapValue(record, record.size() == 0 ? null : record.get(0), type, type, AnnotationMetadata.EMPTY_METADATA)));
        }
        return results;
    }

    final Map<String, Object> encodeParameters(Map<String, Object> parameters) {
        return queryPreparer.encodeParameters(parameters, this::encodeValue);
    }

    /**
     * Binds the parameters of a prepared query and applies sorting, limits and the path limit.
     *
     * @param preparedQuery The prepared query
     * @param applyLimits   Whether to apply sorting and limits from the method arguments
     * @return The query
     */
    protected GraphQuery prepare(PreparedQuery<?, ?> preparedQuery, boolean applyLimits) {
        return queryPreparer.prepare(preparedQuery, applyLimits, this::getEntity, this::appendSortAndLimit);
    }

    /**
     * Rejects a cursored pageable: without keyset pagination an offset page would hand out cursors that do not work.
     *
     * @param pageable The pageable
     */
    static void checkOffsetPageable(Pageable pageable) {
        GraphQueryPreparer.checkOffsetPageable(pageable);
    }

    static void applyDirection(PreparedQuery<?, ?> preparedQuery, StringBuilder query) {
        GraphQueryPreparer.applyDirection(preparedQuery, query);
    }

    /**
     * Appends the ordering and limits requested by method arguments to a query. A query that cannot
     * take them, because it is an explicit query or already sorts or limits itself, is rejected
     * rather than silently returned unsorted or unpaged.
     *
     * @param query  The query
     * @param entity The root entity
     * @param sort   The sort
     * @param limit  The limit
     */
    protected void appendSortAndLimit(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort, Limit limit) {
        queryPreparer.appendSortAndLimit(query, entity, sort, limit);
    }

    final <R> @Nullable R mapRecord(PreparedQuery<?, R> preparedQuery, GraphRecord record) {
        return resultMapper.mapRecord(preparedQuery, record);
    }

    final @Nullable Object mapValue(GraphRecord record, @Nullable Object first, Class<?> resultType, Class<?> nodeType, AnnotationMetadata annotationMetadata) {
        return mapValue(record, first, resultType, nodeType, nodeType, annotationMetadata);
    }

    /**
     * Maps a row to the result type of a method.
     *
     * @param record             The row
     * @param first              The first value of the row, or null
     * @param resultType         The result type
     * @param nodeType           The type of the nodes in the result, and of the start node of a relationship
     * @param targetNodeType     The type of the end node of a relationship
     * @param annotationMetadata The annotation metadata of the method
     * @return The value
     */
    final @Nullable Object mapValue(GraphRecord record, @Nullable Object first, Class<?> resultType, Class<?> nodeType,
                                    Class<?> targetNodeType, AnnotationMetadata annotationMetadata) {
        return resultMapper.mapValue(record, first, resultType, nodeType, targetNodeType, annotationMetadata);
    }

    final <T> T readEntity(RuntimePersistentEntity<T> entity, GraphRecord record, AnnotationMetadata annotationMetadata) {
        return resultMapper.readEntity(entity, record, annotationMetadata);
    }

    final <E> RuntimePersistentEntity<E> resolveEntity(Class<E> type) {
        return getEntity(type);
    }

    // Writes

    @Override
    public <T> T persist(InsertOperation<T> operation) {
        return writeInTransaction(operation.getAnnotationMetadata(), session -> new Persister(session, operation.getAnnotationMetadata(), operation.getRepositoryType())
            .save(getEntity(operation.getRootEntity()), operation.getEntity(), true));
    }

    @Override
    public <T> Iterable<T> persistAll(InsertBatchOperation<T> operation) {
        return writeInTransaction(operation.getAnnotationMetadata(), session -> {
            Persister persister = new Persister(session, operation.getAnnotationMetadata(), operation.getRepositoryType());
            return persister.saveAll(getEntity(operation.getRootEntity()), operation, true);
        });
    }

    @Override
    public <T> T update(UpdateOperation<T> operation) {
        return writeInTransaction(operation.getAnnotationMetadata(), session -> new Persister(session, operation.getAnnotationMetadata(), operation.getRepositoryType())
            .save(getEntity(operation.getRootEntity()), operation.getEntity(), false));
    }

    @Override
    public <T> Iterable<T> updateAll(UpdateBatchOperation<T> operation) {
        return writeInTransaction(operation.getAnnotationMetadata(), session -> {
            Persister persister = new Persister(session, operation.getAnnotationMetadata(), operation.getRepositoryType());
            return persister.saveAll(getEntity(operation.getRootEntity()), operation, false);
        });
    }

    @Override
    public <T> int delete(DeleteOperation<T> operation) {
        return writeInTransaction(operation.getAnnotationMetadata(), session -> new Persister(session, operation.getAnnotationMetadata(), operation.getRepositoryType())
            .delete(getEntity(operation.getRootEntity()), operation.getEntity()));
    }

    @Override
    public <T> Optional<Number> deleteAll(DeleteBatchOperation<T> operation) {
        RuntimePersistentEntity<T> entity = getEntity(operation.getRootEntity());
        if (operation.all()) {
            String query = deleteAllQuery(entity);
            return Optional.of(write(operation.getAnnotationMetadata(), session -> updateCount(session.run(query, Map.of()))));
        }
        List<T> instances = new ArrayList<>();
        operation.forEach(instances::add);
        if (instances.isEmpty()) {
            return Optional.of(0);
        }
        return Optional.of(writeInTransaction(operation.getAnnotationMetadata(), session -> {
            Persister persister = new Persister(session, operation.getAnnotationMetadata(), operation.getRepositoryType());
            if (instances.size() >= 2 && !entity.hasVersion() && deleteByIdsQuery(entity) != null) {
                DeleteNodesOperation<T> batch = new DeleteNodesOperation<>(persister, entity, instances);
                batch.delete();
                return batch.deleted;
            }
            int count = 0;
            for (T instance : instances) {
                count += persister.delete(entity, instance);
            }
            return count;
        }));
    }

    /**
     * The value of a {@link io.micronaut.data.graph.annotation.DynamicRelationships} property after a write replaced
     * its targets with the saved ones, in the types the property declares: a key that is not a string, such as an
     * enum, a set or a single target.
     *
     * @param mapper   The mapper
     * @param entity   The entity
     * @param property The property
     * @param original The value before the write
     * @param written  The saved targets by relationship type
     * @return The value
     */
    static Map<Object, @Nullable Object> dynamicRelationshipsValue(GraphEntityMapper mapper,
                                                                  RuntimePersistentEntity<?> entity,
                                                                  BeanProperty<?, Object> property,
                                                                  Map<?, ?> original,
                                                                  Map<String, List<Object>> written) {
        Argument<?>[] typeParameters = property.asArgument().getTypeParameters();
        Argument<?> keyType = typeParameters.length == 2 ? typeParameters[0] : Argument.OBJECT_ARGUMENT;
        Argument<?> valueType = typeParameters.length == 2 ? typeParameters[1] : Argument.OBJECT_ARGUMENT;
        Map<String, Object> keys = new LinkedHashMap<>();
        for (Object key : original.keySet()) {
            keys.put(mapper.schemalessName(key, RELATIONSHIP_TYPE, entity), key);
        }
        Map<Object, @Nullable Object> value = new LinkedHashMap<>();
        written.forEach((type, targets) -> {
            Object key = keys.getOrDefault(type, type);
            Object before = original.get(key);
            Object targetsValue;
            if (!(before instanceof Iterable<?>) && !Iterable.class.isAssignableFrom(valueType.getType())) {
                // A single target stays one
                targetsValue = targets.isEmpty() ? null : targets.get(0);
            } else if (valueType.getType().isInstance(targets) && valueType.getTypeParameters().length == 0) {
                targetsValue = targets;
            } else {
                targetsValue = mapper.convert(targets, valueType);
            }
            value.put(keyType.getType().isInstance(key) ? key : mapper.convert(key, keyType), targetsValue);
        });
        return value;
    }

    static <B> B withProperty(BeanProperty<B, Object> property, B bean, @Nullable Object value) {
        if (property.isReadOnly()) {
            return property.withValue(bean, value);
        }
        property.set(bean, value);
        return bean;
    }

    /**
     * @return The listener that triggers entity events
     */
    final EntityEventListener<Object> entityEventListener() {
        return entityEventRegistry;
    }

    /**
     * @param entity The root entity
     * @return The query that finds a node by its identifier
     */
    final String findByIdQuery(RuntimePersistentEntity<?> entity) {
        return queryCache.computeIfAbsent("findById:" + entity.getName(), k -> queryBuilder.buildFindByIdQuery(entity));
    }

    /**
     * @param entity The root entity
     * @return The query that deletes all nodes of the entity, returning their count
     */
    final String deleteAllQuery(RuntimePersistentEntity<?> entity) {
        return queryCache.computeIfAbsent("deleteAll:" + entity.getName(), k -> queryBuilder.buildDeleteAllQuery(entity));
    }

    final @Nullable String deleteByIdsQuery(RuntimePersistentEntity<?> entity) {
        if (!queryBuilder.supportsBatchNodeWrites() || !entity.hasIdentity()) {
            return null;
        }
        String key = "deleteByIds:" + entity.getName();
        String cached = queryCache.get(key);
        if (cached != null) {
            return cached;
        }
        String built = queryBuilder.buildDeleteByIdsQuery(entity);
        if (built != null) {
            queryCache.putIfAbsent(key, built);
        }
        return built;
    }

    final <T, D> List<GraphQuery> planDeleteBatch(RuntimePersistentEntity<T> entity,
                                                  List<D> entries,
                                                  java.util.function.Predicate<D> include,
                                                  Function<D, T> extract,
                                                  String query) {
        Set<Object> ids = new LinkedHashSet<>();
        for (D entry : entries) {
            if (!include.test(entry)) {
                continue;
            }
            Object id = mapper.writeIdentity(entity, extract.apply(entry));
            if (id == null) {
                throw new DataAccessException("Cannot delete [" + entity.getSimpleName() + "] without an identifier");
            }
            ids.add(id);
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Object> allIds = new ArrayList<>(ids);
        List<GraphQuery> queries = new ArrayList<>((allIds.size() + EXISTING_ID_BATCH_SIZE - 1) / EXISTING_ID_BATCH_SIZE);
        for (int from = 0; from < allIds.size(); from += EXISTING_ID_BATCH_SIZE) {
            int to = Math.min(allIds.size(), from + EXISTING_ID_BATCH_SIZE);
            queries.add(new GraphQuery(query, Map.of(CypherQueryBuilder.IDS_PARAMETER, allIds.subList(from, to))));
        }
        return queries;
    }

    /**
     * Checks that no schemaless property of the instances has the name of a declared property, for writes that
     * store the schemaless properties in a column of their own, which reads would hide behind the declared column.
     *
     * @param type      The entity type
     * @param instances The instances to write
     * @param <T>       The entity type
     */
    protected final <T> void checkDynamicAttributes(Class<T> type, Iterable<T> instances) {
        RuntimePersistentEntity<T> entity = mapper.getEntity(type);
        for (T instance : instances) {
            mapper.checkDynamicAttributes(entity, instance);
        }
    }

    /**
     * @param query A query in the database's query language, passed to the operations at runtime
     * @return The statement that runs it
     */
    final String finishedQuery(String query) {
        return queryCache.computeIfAbsent("query:" + query, k -> queryBuilder.finishQuery(query));
    }

    /**
     * Plans the query that creates or updates a node.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The query, with the identifier written, or null when the database generates it
     */
    final <T> NodeWrite planNodeWrite(RuntimePersistentEntity<T> entity, T instance) {
        return planNodeWrite(entity, instance, false, null);
    }

    /**
     * Plans the query that creates or updates a node. An insert of an entity with a {@code @Version} property and an
     * assigned identifier writes nothing when a node with the identifier exists, rather than overwrite it. An update
     * of an entity with a {@code @Version} property only matches the node while it still has the version the entity
     * was read with.
     *
     * @param entity          The entity
     * @param instance        The instance
     * @param insert          Whether the node is inserted
     * @param previousVersion The version the entity was read with, or null to write without checking it
     * @param <T>             The entity type
     * @return The query, with the identifier written, or null when the database generates it
     */
    final <T> NodeWrite planNodeWrite(RuntimePersistentEntity<T> entity, T instance, boolean insert, @Nullable Object previousVersion) {
        RuntimePersistentProperty<T> identity = entity.getIdentity();
        Map<String, Object> properties = mapper.writeProperties(entity, instance);
        Object id = mapper.writeIdentity(entity, instance);
        if (identity != null && !GraphEntities.isNativeId(identity) && id == null) {
            throw new DataAccessException("Entity [" + entity.getSimpleName() + "] needs its identifier [" + identity.getName() + "] assigned before it is saved");
        }
        // Checked ahead of the write, so that a label that cannot be stored leaves the node as it was
        String addLabels = addLabelsQuery(entity, instance);
        List<String> names = new ArrayList<>(properties.keySet());
        RuntimePersistentProperty<T> version = entity.hasVersion() ? entity.getVersion() : null;
        boolean versioned = id != null && version != null && previousVersion != null;
        // Saving merges a node on its assigned identifier, but a new versioned entity must not overwrite the node and
        // its version
        boolean assignedInsert = insert && version != null && id != null && identity != null && !GraphEntities.isNativeId(identity);
        String query = nodeWriteQuery(entity, names, id != null, versioned, assignedInsert);
        Map<String, Object> parameters = new LinkedHashMap<>();
        int i = 0;
        for (Object value : properties.values()) {
            parameters.put(CypherQueryBuilder.VALUE_PARAMETER_PREFIX + i++, value);
        }
        if (id != null) {
            parameters.put(CypherQueryBuilder.ID_PARAMETER, id);
        }
        if (versioned && version != null) {
            parameters.put(CypherQueryBuilder.VERSION_PARAMETER, mapper.writeValue(version, previousVersion));
        }
        return new NodeWrite(new GraphQuery(query, parameters), id, versioned ? previousVersion : null, assignedInsert, addLabels);
    }

    private String nodeWriteQuery(RuntimePersistentEntity<?> entity, List<String> names, boolean idPresent, boolean versioned, boolean assignedInsert) {
        String kind = versioned ? "writeVersioned:" : assignedInsert ? "insert:" : "write:";
        String key = kind + entity.getName() + ":" + idPresent + ":" + names;
        return queryCache.computeIfAbsent(key, k -> {
            if (versioned) {
                return queryBuilder.buildUpdateVersionedNodeQuery(entity, names);
            }
            return assignedInsert ? queryBuilder.buildInsertNodeQuery(entity, names) : queryBuilder.buildWriteNodeQuery(entity, names, idPresent);
        });
    }

    /**
     * Builds the statements that create the indexes and unique constraints of entities, and of the node entities their
     * relationships reach, when they do not exist yet.
     *
     * @param entityTypes The entity types
     * @return The statements
     * @since 5.3.0
     */
    protected final List<String> buildCreateIndexStatements(Collection<Class<?>> entityTypes) {
        Map<String, PersistentEntity> entities = new LinkedHashMap<>();
        for (Class<?> entityType : entityTypes) {
            collectReachableNodes(getEntity(entityType), entities);
        }
        List<String> statements = new ArrayList<>();
        for (PersistentEntity entity : entities.values()) {
            statements.addAll(queryBuilder.buildCreateIndexStatements(entity));
        }
        return statements;
    }

    private void collectReachableNodes(PersistentEntity entity, Map<String, PersistentEntity> entities) {
        if (entities.putIfAbsent(entity.getName(), entity) != null) {
            return;
        }
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property instanceof Association association && GraphEntities.isRelationship(association)) {
                collectReachableNodes(GraphEntities.targetNodeEntity(association), entities);
            }
        }
    }

    /**
     * Reads the {@code @Version} property of an instance about to be updated or deleted.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The version, or null if the entity has no version
     */
    final <T> @Nullable Object currentVersion(RuntimePersistentEntity<T> entity, T instance) {
        RuntimePersistentProperty<T> version = entity.hasVersion() ? entity.getVersion() : null;
        return version == null ? null : version.getProperty().get(instance);
    }

    /**
     * Fails a versioned delete that deleted nothing, because the node was changed or deleted since it was read.
     *
     * @param entity          The entity
     * @param previousVersion The version the entity was read with, or null if the delete was not versioned
     * @param deleted         The number of deleted nodes
     */
    final void checkVersionedDelete(RuntimePersistentEntity<?> entity, @Nullable Object previousVersion, long deleted) {
        if (previousVersion != null && entity.hasVersion() && deleted == 0) {
            throw new OptimisticLockException("The node of [" + entity.getSimpleName() + "] was changed or deleted since it was read with version [" + previousVersion + "]");
        }
    }

    /**
     * Plans which batched write a node joins: nodes are created, updated or updated with a version check together,
     * and new versioned nodes with assigned identifiers are inserted without overwriting existing nodes, see
     * {@link #planNodeWrite(RuntimePersistentEntity, Object, boolean, Object)}.
     *
     * @param entity          The entity
     * @param instance        The instance
     * @param insert          Whether the node is inserted
     * @param previousVersion The version the instance was read with, or null
     * @param <T>             The entity type
     * @return The batch
     */
    final <T> NodeBatch planNodeBatch(RuntimePersistentEntity<T> entity, T instance, boolean insert, @Nullable Object previousVersion) {
        RuntimePersistentProperty<T> identity = entity.getIdentity();
        Object id = mapper.writeIdentity(entity, instance);
        if (identity != null && !GraphEntities.isNativeId(identity) && id == null) {
            throw new DataAccessException("Entity [" + entity.getSimpleName() + "] needs its identifier [" + identity.getName() + "] assigned before it is saved");
        }
        List<String> names = List.copyOf(mapper.writeProperties(entity, instance).keySet());
        boolean versioned = id != null && entity.hasVersion() && previousVersion != null;
        boolean assignedInsert = insert && entity.hasVersion() && id != null && identity != null && !GraphEntities.isNativeId(identity);
        // Nodes with assigned identifiers are merged, or inserted when new and versioned, which some databases cannot
        // do for more than one node of an UNWIND
        boolean merge = identity != null && !GraphEntities.isNativeId(identity) && !versioned;
        return new NodeBatch(names, id != null, versioned, assignedInsert, !merge || queryBuilder.supportsBatchedMerge());
    }

    /**
     * The row of a node in a batched write: its index in the batch, identifier, version and properties.
     *
     * @param entity          The entity
     * @param instance        The instance
     * @param index           The index of the node in the batch
     * @param previousVersion The version the node must still have, or null
     * @param <T>             The entity type
     * @return The row
     */
    final <T> Map<String, @Nullable Object> nodeRow(RuntimePersistentEntity<T> entity, T instance, int index, @Nullable Object previousVersion) {
        Map<String, @Nullable Object> row = new LinkedHashMap<>();
        row.put(CypherQueryBuilder.ROW_POSITION, index);
        row.put(CypherQueryBuilder.ID_PARAMETER, mapper.writeIdentity(entity, instance));
        if (previousVersion != null && entity.hasVersion()) {
            row.put(CypherQueryBuilder.VERSION_PARAMETER, mapper.writeValue(entity.getVersion(), previousVersion));
        }
        row.put(CypherQueryBuilder.ROW_PROPERTIES, mapper.writeProperties(entity, instance));
        return row;
    }

    /**
     * Fails a batched write that wrote fewer nodes than it was given. A versioned update or an insert writes all
     * nodes or none.
     *
     * @param entity  The entity
     * @param batch   The batch
     * @param rows    The rows of the nodes in the batch
     * @param written The number of nodes the query returned
     */
    final void checkBatchWritten(RuntimePersistentEntity<?> entity, NodeBatch batch, List<Map<String, @Nullable Object>> rows, int written) {
        int expected = rows.size();
        if (written == expected) {
            return;
        }
        if (batch.versioned()) {
            throw new OptimisticLockException("Expected to update " + expected + " nodes of [" + entity.getSimpleName()
                + "] but not all of them still had the version they were read with, so none was updated");
        }
        if (batch.insert()) {
            throw new EntityExistsException("A node of [" + entity.getSimpleName() + "] with one of the identifiers "
                + rows.stream().map(row -> row.get(CypherQueryBuilder.ID_PARAMETER)).toList() + " already exists, so none was inserted");
        }
        throw new DataAccessException("Expected to write " + expected + " nodes of [" + entity.getSimpleName() + "] but wrote " + written);
    }

    /**
     * Reads the identifier the database generated for a node of a batched write.
     *
     * @param entity The entity
     * @param record The row of the node
     * @return The identifier
     */
    final Object batchGeneratedId(RuntimePersistentEntity<?> entity, GraphRecord record) {
        Object generatedId = mapper.readValue(entity.getIdentity(), record.get(CypherQueryBuilder.ID_PARAMETER));
        if (generatedId == null) {
            throw new DataAccessException("The database returned no identifier for a new node of [" + entity.getSimpleName() + "]");
        }
        return generatedId;
    }

    /**
     * @param entity The entity
     * @param batch  The batch
     * @return The query that writes the nodes of a batch
     */
    final String batchQuery(RuntimePersistentEntity<?> entity, NodeBatch batch) {
        return queryCache.computeIfAbsent("writeNodes:" + entity.getName() + ":" + batch, k -> batch.insert()
            ? queryBuilder.buildInsertNodesQuery(entity, batch.propertyNames())
            : queryBuilder.buildWriteNodesQuery(entity, batch.propertyNames(), batch.idPresent(), batch.versioned()));
    }

    /**
     * Reads the identifier the database generated for a new node from the result of its write query.
     *
     * @param entity  The entity
     * @param write   The write
     * @param records The rows the write returned
     * @return The generated identifier, or null when the identifier was assigned
     */
    final @Nullable Object generatedId(RuntimePersistentEntity<?> entity, NodeWrite write, List<GraphRecord> records) {
        if (records.isEmpty()) {
            if (write.previousVersion() != null) {
                throw new OptimisticLockException("The node of [" + entity.getSimpleName() + "] with identifier [" + write.id()
                    + "] was changed or deleted since it was read with version [" + write.previousVersion() + "]");
            }
            if (write.insert()) {
                throw new EntityExistsException("A node of [" + entity.getSimpleName() + "] with identifier [" + write.id() + "] already exists");
            }
            throw new DataAccessException("No node of [" + entity.getSimpleName() + "] with identifier [" + write.id() + "] to update");
        }
        RuntimePersistentProperty<?> identity = entity.getIdentity();
        if (identity == null || !GraphEntities.isNativeId(identity) || write.id() != null) {
            return null;
        }
        Object generatedId = mapper.readValue(identity, records.get(0).get(CypherQueryBuilder.ID_PARAMETER));
        if (generatedId == null) {
            throw new DataAccessException("The database returned no identifier for the new node of [" + entity.getSimpleName() + "]");
        }
        return generatedId;
    }

    /**
     * Builds the query that adds the dynamic labels of an instance, which rejects a label that cannot be stored.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The query, or null if the instance has no dynamic labels
     */
    final <T> @Nullable String addLabelsQuery(RuntimePersistentEntity<T> entity, T instance) {
        List<String> labels = mapper.dynamicLabels(entity, instance);
        return labels.isEmpty() ? null : queryBuilder.buildAddLabelsQuery(entity, labels);
    }

    /**
     * Plans the query that adds the dynamic labels of an instance to its node.
     *
     * @param entity    The entity
     * @param addLabels The query that adds the labels, see {@link #addLabelsQuery}, or null
     * @param instance  The saved instance
     * @param <T>       The entity type
     * @return The query, or null if the instance has no dynamic labels
     */
    final <T> @Nullable GraphQuery planAddLabels(RuntimePersistentEntity<T> entity, @Nullable String addLabels, T instance) {
        if (addLabels == null) {
            return null;
        }
        Object nodeId = mapper.writeIdentity(entity, instance);
        if (nodeId == null) {
            throw new DataAccessException("Cannot add labels to [" + entity.getSimpleName() + "] without an identifier");
        }
        return new GraphQuery(addLabels, Map.of(CypherQueryBuilder.ID_PARAMETER, nodeId));
    }

    /**
     * Plans the query that links an owner to a target node with the relationship of an association.
     *
     * @param association          The association
     * @param owner                The owning entity
     * @param target               The target entity
     * @param fromId               The identifier of the owner
     * @param toId                 The identifier of the target
     * @param properties           The relationship properties
     * @param relationshipIdentity The identity of the relationship entity, or null
     * @param mode                 How the relationship is written
     * @param relationshipId       The identifier of the relationship to update, or null
     * @return The query
     */
    final GraphQuery planLink(RuntimeAssociation<?> association,
                        RuntimePersistentEntity<?> owner,
                        RuntimePersistentEntity<?> target,
                        @Nullable Object fromId,
                        @Nullable Object toId,
                        Map<String, Object> properties,
                        @Nullable RuntimePersistentProperty<?> relationshipIdentity,
                        RelationshipTarget.LinkMode mode,
                        @Nullable Object relationshipId) {
        if (fromId == null || toId == null) {
            throw new DataAccessException("Cannot link [" + association.getName() + "] without the identifiers of both nodes");
        }
        List<String> names = new ArrayList<>(properties.keySet());
        String key = "link:" + mode + ":" + owner.getName() + ":" + association.getName() + ":" + names;
        String query = queryCache.computeIfAbsent(key, k -> switch (mode) {
            case MERGE -> queryBuilder.buildLinkQuery(association, owner, target, names, relationshipIdentity);
            case CREATE -> queryBuilder.buildCreateLinkQuery(association, owner, target, names, Objects.requireNonNull(relationshipIdentity));
            case UPDATE -> queryBuilder.buildUpdateLinkQuery(association, owner, target, names, Objects.requireNonNull(relationshipIdentity));
        });
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put(CypherQueryBuilder.LINK_FROM_PARAMETER, fromId);
        parameters.put(CypherQueryBuilder.LINK_TO_PARAMETER, toId);
        if (relationshipId != null) {
            parameters.put(CypherQueryBuilder.ID_PARAMETER, relationshipId);
        }
        int i = 0;
        for (Object value : properties.values()) {
            parameters.put(CypherQueryBuilder.VALUE_PARAMETER_PREFIX + i++, value);
        }
        return new GraphQuery(query, parameters);
    }

    /**
     * Plans the query that links an owner to many target nodes with relationships that have no identifier, one row
     * per relationship. The rows write the same relationship properties.
     *
     * @param association   The association
     * @param owner         The owning entity
     * @param target        The target entity
     * @param rows          The rows
     * @param propertyNames The stored names of the relationship properties every row writes
     * @return The query
     */
    final GraphQuery planLinks(RuntimeAssociation<?> association,
                               RuntimePersistentEntity<?> owner,
                               RuntimePersistentEntity<?> target,
                               List<RelationshipTarget.LinkRow> rows,
                               List<String> propertyNames) {
        String key = "links:" + owner.getName() + ":" + association.getName() + ":" + propertyNames;
        String query = queryCache.computeIfAbsent(key, k -> queryBuilder.buildLinksQuery(association, owner, target, propertyNames, null));
        List<Map<String, Object>> parameters = new ArrayList<>(rows.size());
        for (RelationshipTarget.LinkRow row : rows) {
            Map<String, Object> parameter = new LinkedHashMap<>();
            parameter.put(CypherQueryBuilder.ROW_POSITION, row.position());
            parameter.put(CypherQueryBuilder.LINK_FROM_PARAMETER, row.fromId());
            parameter.put(CypherQueryBuilder.LINK_TO_PARAMETER, row.toId());
            parameter.put(CypherQueryBuilder.ROW_PROPERTIES, row.properties());
            parameters.add(parameter);
        }
        return new GraphQuery(query, Map.of(CypherQueryBuilder.ROWS_PARAMETER, parameters));
    }

    /**
     * Replaces the instances a relationship property holds with the instances that were written, when the write
     * changed any of them.
     *
     * @param property The relationship property
     * @param bean     The owner
     * @param many     Whether the property holds many instances
     * @param items    The instances the property held
     * @param written  The written instances
     * @param <B>      The owner type
     * @return The owner holding the written instances
     */
    final <B> B withWritten(BeanProperty<B, Object> property, B bean, boolean many, List<Object> items, List<Object> written) {
        if (RelationshipTarget.sameItems(items, written)) {
            return bean;
        }
        Object value = many ? conversionService.convertRequired(written, property.asArgument()) : written.get(0);
        return withProperty(property, bean, value);
    }

    /**
     * Plans the query that removes the other relationships of a single-valued association, which holds one
     * relationship, so that linking a new target replaces the old. A value that is null is left alone, as it may be
     * an association that was not fetched.
     *
     * @param association The association
     * @param owner       The owning entity
     * @param target      The target entity
     * @param fromId      The identifier of the owner
     * @param toId        The identifier of the target
     * @param created     Whether the owner was only just created, so that nothing can be linked to it yet
     * @return The query, or null when there is nothing to remove
     */
    final @Nullable GraphQuery planUnlinkOthers(RuntimeAssociation<?> association,
                                                RuntimePersistentEntity<?> owner,
                                                RuntimePersistentEntity<?> target,
                                                @Nullable Object fromId,
                                                @Nullable Object toId,
                                                boolean created) {
        if (created || !association.getKind().isSingleEnded() || fromId == null || toId == null) {
            return null;
        }
        String key = "unlink:" + owner.getName() + ":" + association.getName();
        String query = queryCache.computeIfAbsent(key, k -> queryBuilder.buildUnlinkOthersQuery(association, owner, target));
        return new GraphQuery(query, Map.of(CypherQueryBuilder.LINK_FROM_PARAMETER, fromId, CypherQueryBuilder.LINK_TO_PARAMETER, toId));
    }

    /**
     * The targets of a dynamic relationship: a collection of them, or a single one.
     */
    @SuppressWarnings("unchecked")
    static Iterable<Object> dynamicTargets(@Nullable Object value) {
        if (value instanceof Iterable<?> iterable) {
            // Only read
            return (Iterable<Object>) iterable;
        }
        return value == null ? List.of() : List.of(value);
    }

    /**
     * Relationship entities are not persisted on their own, so nothing else populates an identifier that is not
     * assigned by the database.
     *
     * @param associated   The relationship entity
     * @param identity     Its identity
     * @param relationship The relationship
     * @return The relationship with its identifier
     */
    private Object populateRelationshipId(RuntimePersistentEntity<Object> associated, RuntimePersistentProperty<Object> identity, Object relationship) {
        DefaultEntityEventContext<Object> event = new DefaultEntityEventContext<>(associated, relationship);
        entityEventRegistry.prePersist(event);
        Object item = event.getEntity();
        if (mapper.writeIdentity(associated, item) == null) {
            throw new DataAccessException("Relationship [" + associated.getSimpleName() + "] needs its identifier [" + identity.getName() + "] assigned before it is saved");
        }
        return item;
    }

    /**
     * Populates the identifiers of written relationship entities that are not assigned by the database. An instance
     * held twice is given one identifier.
     *
     * @param target  The target of the association
     * @param written The written relationship entities, replaced in place
     * @return The written relationship entities
     */
    final List<Object> populateRelationshipIds(RelationshipTarget target, List<Object> written) {
        RuntimePersistentProperty<Object> identity = target.identity();
        if (identity == null || GraphEntities.isNativeId(identity)) {
            return written;
        }
        Map<Object, Object> populated = new IdentityHashMap<>();
        written.replaceAll(item -> populated.computeIfAbsent(item, i -> mapper.writeIdentity(target.associated(), i) == null ? populateRelationshipId(target.associated(), identity, i) : i));
        return written;
    }

    /**
     * Plans the query that removes the other relationships of a single-valued association to relationship entities.
     * A relationship entity with an identifier can be replaced by another one to the same node, so all that may stay
     * is the relationship to the given node with the given identifier. Nothing stays of a relationship that has no
     * identifier yet. The other node may already have linked an undirected relationship to a node that was only just
     * created.
     *
     * @param association          The association
     * @param owner                The owning entity
     * @param target               The target entity
     * @param relationshipIdentity The identity of the relationship entity
     * @param fromId               The identifier of the owner
     * @param toId                 The identifier of the target
     * @param relationshipId       The identifier of the relationship to keep, or null to keep none
     * @param created              Whether the owner was only just created
     * @return The query, or null when there is nothing to remove
     */
    final @Nullable GraphQuery planUnlinkOtherRelationships(RuntimeAssociation<?> association,
                                                            RuntimePersistentEntity<?> owner,
                                                            RuntimePersistentEntity<?> target,
                                                            RuntimePersistentProperty<?> relationshipIdentity,
                                                            @Nullable Object fromId,
                                                            @Nullable Object toId,
                                                            @Nullable Object relationshipId,
                                                            boolean created) {
        boolean unlinked = created && GraphEntities.direction(association) != Direction.UNDIRECTED;
        if (unlinked || !association.getKind().isSingleEnded() || fromId == null || toId == null) {
            return null;
        }
        String key = "unlinkRelationships:" + owner.getName() + ":" + association.getName() + ":" + (relationshipId != null);
        String query = queryCache.computeIfAbsent(key, k -> queryBuilder.buildUnlinkOtherRelationshipsQuery(association, owner, target, relationshipId != null ? relationshipIdentity : null));
        Map<String, Object> parameters = relationshipId == null
            ? Map.of(CypherQueryBuilder.LINK_FROM_PARAMETER, fromId)
            : Map.of(CypherQueryBuilder.LINK_FROM_PARAMETER, fromId, CypherQueryBuilder.LINK_TO_PARAMETER, toId, CypherQueryBuilder.ID_PARAMETER, relationshipId);
        return new GraphQuery(query, parameters);
    }

    /**
     * Plans the query that looks up a related node with an identifier the application assigned, which says nothing
     * about whether the node exists, as a new node has one too.
     *
     * @param entity   The entity
     * @param instance The related node
     * @return The query, or null when the identifier alone decides it, see {@link #newWithoutLookup}
     */
    final @Nullable GraphQuery planFindExisting(RuntimePersistentEntity<?> entity, Object instance) {
        RuntimePersistentProperty<?> identity = entity.getIdentity();
        Object id = mapper.writeIdentity((RuntimePersistentEntity<Object>) entity, instance);
        if (identity == null || id == null || GraphEntities.isNativeId(identity)) {
            return null;
        }
        return new GraphQuery(findByIdQuery((RuntimePersistentEntity<Object>) entity), Map.of(CypherQueryBuilder.ID_PARAMETER, id));
    }

    /**
     * Plans the batched queries that find which of the targets with assigned identifiers already exist, or returns an
     * empty list when there are fewer than two distinct identifiers or the dialect does not support batched lookup.
     *
     * @param entity  The entity
     * @param targets The candidate target nodes
     * @param saved   Nodes already tracked as saved in this operation
     * @return The batched lookup queries, or an empty list
     */
    final List<GraphQuery> planFindExistingBatch(RuntimePersistentEntity<?> entity, List<?> targets, Map<?, ?> saved) {
        if (targets.size() < 2 || !entity.hasIdentity()) {
            return List.of();
        }
        RuntimePersistentProperty<?> identity = entity.getIdentity();
        if (GraphEntities.isNativeId(identity)) {
            return List.of();
        }
        String query = queryBuilder.buildFindExistingIdsQuery(entity);
        if (query == null) {
            return List.of();
        }
        Set<Object> encodedIds = new LinkedHashSet<>();
        for (Object target : targets) {
            if (!saved.containsKey(target)) {
                Object encodedId = mapper.writeIdentity((RuntimePersistentEntity<Object>) entity, target);
                if (encodedId != null) {
                    encodedIds.add(encodedId);
                }
            }
        }
        if (encodedIds.size() < 2) {
            return List.of();
        }
        List<Object> allIds = new ArrayList<>(encodedIds);
        List<GraphQuery> queries = new ArrayList<>((allIds.size() + EXISTING_ID_BATCH_SIZE - 1) / EXISTING_ID_BATCH_SIZE);
        for (int from = 0; from < allIds.size(); from += EXISTING_ID_BATCH_SIZE) {
            int to = Math.min(allIds.size(), from + EXISTING_ID_BATCH_SIZE);
            queries.add(new GraphQuery(query, Map.of(CypherQueryBuilder.IDS_PARAMETER, allIds.subList(from, to))));
        }
        return queries;
    }

    final <E> void collectExistingIds(RuntimePersistentEntity<E> entity, List<GraphRecord> records, Set<Object> existingIds) {
        RuntimePersistentProperty<E> identity = entity.getIdentity();
        for (GraphRecord record : records) {
            if (record.size() > 0) {
                Object id = mapper.readValue(identity, record.get(0));
                if (id != null) {
                    existingIds.add(id);
                }
            }
        }
    }

    final <E> boolean isNewInBatch(RuntimePersistentEntity<E> entity, E target, Set<Object> existingIds) {
        if (newWithoutLookup(entity, target)) {
            return true;
        }
        RuntimePersistentProperty<E> identity = entity.getIdentity();
        if (GraphEntities.isNativeId(identity)) {
            return false;
        }
        Object id = identity.getProperty().get(target);
        return id == null || !existingIds.contains(id);
    }

    /**
     * Whether a related node without a lookup is written for the first time: one without an identifier is, and a
     * database-assigned identifier means it was saved before.
     *
     * @param entity   The entity
     * @param instance The related node
     * @return Whether the node is new
     */
    final boolean newWithoutLookup(RuntimePersistentEntity<?> entity, Object instance) {
        return entity.getIdentity() == null || mapper.writeIdentity((RuntimePersistentEntity<Object>) entity, instance) == null;
    }

    /**
     * Plans the query that links an owner to a target node with a relationship the owner does not declare.
     *
     * @param owner  The owning entity
     * @param target The target entity
     * @param type   The relationship type
     * @param fromId The identifier of the owner
     * @param toId   The identifier of the target
     * @return The query
     */
    final GraphQuery planDynamicLink(RuntimePersistentEntity<?> owner, RuntimePersistentEntity<?> target, String type,
                               @Nullable Object fromId, @Nullable Object toId) {
        if (fromId == null || toId == null) {
            throw new DataAccessException("Cannot link a [" + type + "] relationship without the identifiers of both nodes");
        }
        try {
            // The type comes from a schemaless map and becomes part of the query text
            GraphEntities.requireName(type);
        } catch (IllegalArgumentException e) {
            throw new DataAccessException("Relationship type [" + type + "] of [" + owner.getSimpleName() + "] cannot be stored: " + e.getMessage(), e);
        }
        String key = "dynamicLink:" + owner.getName() + ":" + target.getName() + ":" + type;
        String query = queryCache.computeIfAbsent(key, k -> queryBuilder.buildDynamicLinkQuery(owner, target, type));
        return new GraphQuery(query, Map.of(CypherQueryBuilder.LINK_FROM_PARAMETER, fromId, CypherQueryBuilder.LINK_TO_PARAMETER, toId));
    }

    /**
     * Plans the query that deletes a node with its relationships.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The query
     */
    final <T> GraphQuery planDelete(RuntimePersistentEntity<T> entity, T instance) {
        return planDelete(entity, instance, null);
    }

    /**
     * Plans the query that deletes a node with its relationships. A delete of an entity with a {@code @Version}
     * property only matches the node while it still has the version the entity was read with.
     *
     * @param entity          The entity
     * @param instance        The instance
     * @param previousVersion The version the entity was read with, or null to delete without checking it
     * @param <T>             The entity type
     * @return The query
     */
    final <T> GraphQuery planDelete(RuntimePersistentEntity<T> entity, T instance, @Nullable Object previousVersion) {
        Object id = mapper.writeIdentity(entity, instance);
        if (id == null) {
            throw new DataAccessException("Cannot delete [" + entity.getSimpleName() + "] without an identifier");
        }
        RuntimePersistentProperty<T> version = entity.hasVersion() ? entity.getVersion() : null;
        if (version != null && previousVersion != null) {
            String query = queryCache.computeIfAbsent("deleteVersioned:" + entity.getName(), k -> queryBuilder.buildDeleteVersionedNodeQuery(entity));
            return new GraphQuery(query, Map.of(CypherQueryBuilder.ID_PARAMETER, id,
                CypherQueryBuilder.VERSION_PARAMETER, mapper.writeValue(version, previousVersion)));
        }
        String query = queryCache.computeIfAbsent("delete:" + entity.getName(), k -> queryBuilder.buildDeleteByIdQuery(entity));
        return new GraphQuery(query, Map.of(CypherQueryBuilder.ID_PARAMETER, id));
    }

    /**
     * Whether two instances are the same node. Their conflict is not seen by batched queries, as an insert only
     * looks for nodes that already exist and a version check passes for both, so they are saved one at a time.
     *
     * @param entity    The entity
     * @param instances The distinct instances
     * @param <T>       The entity type
     * @return Whether an identifier is repeated
     */
    final <T> boolean repeatsIdentifier(RuntimePersistentEntity<T> entity, List<T> instances) {
        Set<Object> identifiers = new HashSet<>();
        for (T instance : instances) {
            Object id = mapper.writeIdentity(entity, instance);
            if (id != null && !identifiers.add(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A query that writes a node.
     *
     * @param query           The query
     * @param id              The written identifier, or null when the database generates it
     * @param previousVersion The version the update checks, or null if it does not check one
     * @param insert          Whether the query inserts a versioned node with an assigned identifier, writing nothing if it exists
     * @param addLabels       The query that adds the dynamic labels of the node, or null
     */
    record NodeWrite(GraphQuery query, @Nullable Object id, @Nullable Object previousVersion, boolean insert, @Nullable String addLabels) {
    }

    /**
     * The kind of a batched node write: nodes written together set the same properties.
     *
     * @param propertyNames The stored names of the properties the nodes write
     * @param idPresent     Whether the nodes have identifiers
     * @param versioned     Whether the write checks the version of the nodes
     * @param insert        Whether the write inserts versioned nodes with assigned identifiers, writing none if one exists
     * @param batched       Whether the nodes are written with one query, or one at a time
     */
    record NodeBatch(List<String> propertyNames, boolean idPresent, boolean versioned, boolean insert, boolean batched) {
    }

    /**
     * A query ready to run.
     *
     * @param query      The query text
     * @param parameters The encoded parameters
     */
    protected record GraphQuery(String query, Map<String, Object> parameters) {
    }

    /**
     * Writes entities and their relationships within one session.
     */
    final class Persister {
        final Map<Object, Object> saved = new IdentityHashMap<>();
        final PendingLinks<Runnable> unlinked = new PendingLinks<>();
        private final GraphSession session;
        private final OperationContext context;

        private Persister(GraphSession session, AnnotationMetadata annotationMetadata, Class<?> repositoryType) {
            this.session = session;
            this.context = new OperationContext(annotationMetadata, repositoryType);
        }

        <T> T save(RuntimePersistentEntity<T> entity, T instance, boolean insert) {
            link(instance);
            Object existing = saved.get(instance);
            if (existing != null) {
                return (T) existing;
            }
            saved.put(instance, instance);
            NodeOperation<T> operation = new NodeOperation<>(this, entity, instance, insert);
            if (insert) {
                operation.persist();
            } else {
                operation.update();
            }
            T result = operation.getEntity();
            saved.put(instance, result);
            return result;
        }

        <T> List<T> saveAll(RuntimePersistentEntity<T> entity, Iterable<T> instances, boolean insert) {
            List<T> list = new ArrayList<>();
            instances.forEach(list::add);
            // An instance passed twice is written once, as save() does for an instance it meets again
            Set<T> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            List<T> distinct = new ArrayList<>(list.size());
            for (T instance : list) {
                if (seen.add(instance)) {
                    distinct.add(instance);
                }
            }
            if (distinct.size() < 2 || !queryBuilder.supportsBatchNodeWrites() || repeatsIdentifier(entity, distinct)) {
                List<T> results = new ArrayList<>(list.size());
                for (T instance : list) {
                    results.add(save(entity, instance, insert));
                }
                return results;
            }
            // Recorded ahead of the entity events, which may replace an immutable instance that another node of the
            // batch relates to
            for (T instance : distinct) {
                saved.put(instance, instance);
            }
            NodesOperation<T> operation = new NodesOperation<>(this, entity, distinct, insert);
            if (insert) {
                operation.persist();
            } else {
                operation.update();
            }
            List<T> written = operation.getEntities();
            Map<T, T> results = new IdentityHashMap<>();
            for (int i = 0; i < distinct.size(); i++) {
                results.put(distinct.get(i), written.get(i));
            }
            List<T> ordered = new ArrayList<>(list.size());
            for (T instance : list) {
                ordered.add(results.get(instance));
            }
            return ordered;
        }

        /**
         * Links the relationships of a node of a batch that is not yet linked, so that a node relating to it is
         * given the complete instance, as it is when it saves the related node itself.
         *
         * @param instance The instance the save was called with
         */
        void link(Object instance) {
            unlinked.take(instance).forEachRemaining(Runnable::run);
        }

        /**
         * Records the instance that now stands for a node whose write completed, so that a related
         * node that links back to it while its relationships are still being written sees the
         * instance carrying the generated identifier rather than the original. The two differ for
         * immutable entities such as records.
         *
         * @param instance The instance the save was called with
         * @param written  The instance after the node was written
         */
        void written(Object instance, Object written) {
            saved.put(instance, written);
        }

        /**
         * Saves the nodes an association relates an owner to, as its cascade declares: nodes already saved by this
         * persister stand for themselves, new nodes are created together and existing nodes are updated together,
         * or linked as they are when the association does not cascade to them.
         *
         * @param association The association
         * @param owner       The owning entity
         * @param entity      The target entity
         * @param targets     The target instances
         * @param <E>         The target type
         * @return The saved instances, in the order of the targets
         */
        <E> List<E> saveTargets(RuntimeAssociation<?> association, RuntimePersistentEntity<?> owner, RuntimePersistentEntity<E> entity, List<E> targets) {
            List<E> results = new ArrayList<>(Collections.nCopies(targets.size(), (E) null));
            for (E target : targets) {
                link(target);
            }
            boolean cascadesPersist = RelationshipTarget.cascadesPersist(association);
            Set<Object> existingIds = null;
            if (cascadesPersist) {
                List<GraphQuery> lookups = planFindExistingBatch(entity, targets, saved);
                if (!lookups.isEmpty()) {
                    existingIds = new HashSet<>();
                    for (GraphQuery lookup : lookups) {
                        collectExistingIds(entity, run(lookup).records(), existingIds);
                    }
                }
            }
            Map<E, List<Integer>> toInsert = new IdentityHashMap<>();
            Map<E, List<Integer>> toUpdate = new IdentityHashMap<>();
            for (int i = 0; i < targets.size(); i++) {
                E target = targets.get(i);
                Object existing = saved.get(target);
                if (existing != null) {
                    results.set(i, (E) existing);
                } else {
                    boolean targetNew;
                    if (!cascadesPersist) {
                        targetNew = newWithoutLookup(entity, target);
                    } else if (existingIds != null) {
                        targetNew = isNewInBatch(entity, target, existingIds);
                    } else {
                        targetNew = isNew(entity, target);
                    }
                    if (targetNew) {
                        if (!cascadesPersist) {
                            throw RelationshipTarget.targetNotPersisted(association, owner, entity);
                        }
                        toInsert.computeIfAbsent(target, k -> new ArrayList<>()).add(i);
                    } else if (RelationshipTarget.cascadesUpdate(association)) {
                        toUpdate.computeIfAbsent(target, k -> new ArrayList<>()).add(i);
                    } else {
                        results.set(i, target);
                    }
                }
            }
            saveGroup(entity, toInsert, true, results);
            saveGroup(entity, toUpdate, false, results);
            return results;
        }

        private <E> void saveGroup(RuntimePersistentEntity<E> entity, Map<E, List<Integer>> group, boolean insert, List<E> results) {
            RelationshipTarget.resolveSaved(group, saved, results);
            if (group.isEmpty()) {
                return;
            }
            List<E> savedTargets = saveAll(entity, new ArrayList<>(group.keySet()), insert);
            int i = 0;
            for (List<Integer> positions : group.values()) {
                E savedTarget = savedTargets.get(i++);
                for (int position : positions) {
                    results.set(position, savedTarget);
                }
            }
        }

        /**
         * Whether a related node is written for the first time, which decides the lifecycle it goes through. A
         * database-assigned identifier means it was saved before. An identifier the application assigned says
         * nothing, as a new node has one too, so the database is asked.
         *
         * @param entity   The entity
         * @param instance The related node
         * @return Whether the node is new
         */
        <E> boolean isNew(RuntimePersistentEntity<E> entity, E instance) {
            GraphQuery lookup = saved.containsKey(instance) ? null : planFindExisting(entity, instance);
            if (lookup == null) {
                return newWithoutLookup(entity, instance);
            }
            return run(lookup).records().isEmpty();
        }

        <T> int delete(RuntimePersistentEntity<T> entity, T instance) {
            DeleteNodeOperation<T> operation = new DeleteNodeOperation<>(this, entity, instance);
            operation.delete();
            return operation.deleted;
        }

        GraphResult run(GraphQuery query) {
            return session.run(query.query(), query.parameters());
        }
    }

    /**
     * Writes one node and links its relationships.
     *
     * @param <T> The entity type
     */
    private final class NodeOperation<T> extends AbstractSyncEntityOperations<OperationContext, T, RuntimeException> {
        private final Persister persister;
        private final T original;
        private @Nullable Object previousVersion;
        private boolean created;

        NodeOperation(Persister persister, RuntimePersistentEntity<T> entity, T instance, boolean insert) {
            super(persister.context, AbstractGraphRepositoryOperations.this.noCascade, entityEventRegistry, entity, AbstractGraphRepositoryOperations.this.conversionService, instance, insert);
            this.persister = persister;
            this.original = instance;
        }

        @Override
        protected void cascadePre(Relation.Cascade cascadeType) {
            // Relationships are written after the node, see execute()
        }

        @Override
        protected void cascadePost(Relation.Cascade cascadeType) {
            // Relationships are written after the node, see execute()
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            previousVersion = insert ? null : currentVersion(persistentEntity, entity);
        }

        @Override
        protected void failed(Exception e, String operation) {
            if (e instanceof EntityExistsException entityExists) {
                throw entityExists;
            }
            super.failed(e, operation);
        }

        @Override
        protected void execute() {
            NodeWrite write = planNodeWrite(persistentEntity, entity, insert, previousVersion);
            List<GraphRecord> records = persister.run(write.query()).records();
            Object generatedId = generatedId(persistentEntity, write, records);
            RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
            if (generatedId != null && identity != null) {
                entity = updateEntityId((BeanProperty<T, Object>) identity.getProperty(), entity, generatedId);
                created = true;
            }
            entity = new GraphRelationshipWriter<>(AbstractGraphRepositoryOperations.this, persister, persistentEntity, original, entity, write.addLabels(), created).write();
        }
    }

    /**
     * Writes nodes of one entity with one query per kind of write, then links the relationships of each node.
     *
     * @param <T> The entity type
     */
    private final class NodesOperation<T> extends AbstractSyncEntitiesOperations<OperationContext, T, RuntimeException> {
        private final Persister persister;
        private final Map<Data, Object> previousVersions = new IdentityHashMap<>();
        private final Set<Data> created = Collections.newSetFromMap(new IdentityHashMap<>());
        // The instances the save was called with: the entity events and a node write may replace an immutable instance
        private final Map<Data, T> originals = new IdentityHashMap<>();

        NodesOperation(Persister persister, RuntimePersistentEntity<T> entity, Iterable<T> instances, boolean insert) {
            super(persister.context, AbstractGraphRepositoryOperations.this.noCascade, AbstractGraphRepositoryOperations.this.conversionService, entityEventRegistry, entity, instances, insert);
            this.persister = persister;
            for (Data d : entities) {
                originals.put(d, d.entity);
            }
        }

        @Override
        protected void cascadePre(Relation.Cascade cascadeType) {
            // Relationships are written after the nodes, see execute()
        }

        @Override
        protected void failed(Exception e, String operation) {
            if (e instanceof EntityExistsException entityExists) {
                throw entityExists;
            }
            super.failed(e, operation);
        }

        @Override
        protected void cascadePost(Relation.Cascade cascadeType) {
            // Relationships are written after the nodes, see execute()
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            if (insert) {
                return;
            }
            for (Data d : entities) {
                Object version = currentVersion(persistentEntity, d.entity);
                if (version != null) {
                    previousVersions.put(d, version);
                }
            }
        }

        @Override
        protected void execute() {
            List<Data> pending = new ArrayList<>();
            for (Data d : entities) {
                if (!d.vetoed) {
                    pending.add(d);
                }
            }
            Map<NodeBatch, List<Data>> batches = new LinkedHashMap<>();
            Map<Data, @Nullable String> addLabels = new IdentityHashMap<>();
            for (Data d : pending) {
                // Checked ahead of the writes, so that a label that cannot be stored leaves the nodes as they were
                addLabels.put(d, addLabelsQuery(persistentEntity, d.entity));
                NodeBatch batch = planNodeBatch(persistentEntity, d.entity, insert, previousVersions.get(d));
                batches.computeIfAbsent(batch, k -> new ArrayList<>()).add(d);
            }
            batches.forEach(this::writeNodes);
            // A node whose relationships are linked first may point to a node later in the batch, which must be
            // found with the identifier it was just given: an immutable instance was replaced by the write
            for (Data d : pending) {
                T original = Objects.requireNonNull(originals.get(d));
                persister.written(original, d.entity);
                persister.unlinked.add(original, () -> PendingLinks.relatedNodes(mapper, persistentEntity, d.entity), () -> {
                    d.entity = new GraphRelationshipWriter<>(AbstractGraphRepositoryOperations.this, persister, persistentEntity, original, d.entity, addLabels.get(d), created.contains(d)).write();
                    persister.saved.put(original, d.entity);
                    persister.saved.put(d.entity, d.entity);
                });
            }
            for (Data d : pending) {
                persister.link(Objects.requireNonNull(originals.get(d)));
            }
        }

        private void writeNodes(NodeBatch batch, List<Data> nodes) {
            if (!batch.batched()) {
                for (Data d : nodes) {
                    NodeWrite write = planNodeWrite(persistentEntity, d.entity, insert, previousVersions.get(d));
                    generatedId(persistentEntity, write, persister.run(write.query()).records());
                }
                return;
            }
            List<Map<String, @Nullable Object>> rows = new ArrayList<>(nodes.size());
            for (int i = 0; i < nodes.size(); i++) {
                Data d = nodes.get(i);
                rows.add(nodeRow(persistentEntity, d.entity, i, batch.versioned() ? previousVersions.get(d) : null));
            }
            List<GraphRecord> records = persister.run(new GraphQuery(batchQuery(persistentEntity, batch), Map.of(CypherQueryBuilder.ROWS_PARAMETER, rows))).records();
            checkBatchWritten(persistentEntity, batch, rows, records.size());
            RuntimePersistentProperty<T> identity = persistentEntity.getIdentity();
            if (batch.idPresent() || identity == null || !GraphEntities.isNativeId(identity)) {
                return;
            }
            for (GraphRecord graphRecord : records) {
                Data d = nodes.get(((Number) Objects.requireNonNull(graphRecord.get(CypherQueryBuilder.ROW_POSITION))).intValue());
                d.entity = updateEntityId(identity.getProperty(), d.entity, batchGeneratedId(persistentEntity, graphRecord));
                created.add(d);
            }
        }
    }

    /**
     * Relationships are written by {@link NodeOperation} after the node, so the cascade operations are never used.
     */
    private static final class RelationshipsWrittenByNode implements SyncCascadeOperations.SyncCascadeOperationsHelper<OperationContext> {

        @Override
        public <T> T persistOne(OperationContext ctx, T entityValue, RuntimePersistentEntity<T> persistentEntity) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> List<T> persistBatch(OperationContext ctx, Iterable<T> entityValues, RuntimePersistentEntity<T> persistentEntity, java.util.function.Predicate<T> predicate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T updateOne(OperationContext ctx, T entityValue, RuntimePersistentEntity<T> persistentEntity) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void persistManyAssociation(OperationContext ctx, RuntimeAssociation runtimeAssociation, Object parentEntityValue,
                                           RuntimePersistentEntity<Object> parentPersistentEntity, Object childEntityValue,
                                           RuntimePersistentEntity<Object> childPersistentEntity) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void persistManyAssociationBatch(OperationContext ctx, RuntimeAssociation runtimeAssociation, Object parentEntityValue,
                                                RuntimePersistentEntity<Object> parentPersistentEntity, Iterable<Object> childEntityValues,
                                                RuntimePersistentEntity<Object> childPersistentEntity) {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * Deletes one node with its relationships.
     *
     * @param <T> The entity type
     */
    private final class DeleteNodeOperation<T> extends AbstractSyncEntityOperations<OperationContext, T, RuntimeException> {
        private final Persister persister;
        private int deleted;
        private @Nullable Object previousVersion;

        DeleteNodeOperation(Persister persister, RuntimePersistentEntity<T> entity, T instance) {
            super(persister.context, AbstractGraphRepositoryOperations.this.noCascade, entityEventRegistry, entity, AbstractGraphRepositoryOperations.this.conversionService, instance, false);
            this.persister = persister;
        }

        @Override
        protected void cascadePre(Relation.Cascade cascadeType) {
            // Deleting a node detaches its relationships, there is nothing to cascade
        }

        @Override
        protected void cascadePost(Relation.Cascade cascadeType) {
            // Deleting a node detaches its relationships, there is nothing to cascade
        }

        @Override
        protected void collectAutoPopulatedPreviousValues() {
            previousVersion = currentVersion(persistentEntity, entity);
        }

        @Override
        protected void execute() {
            deleted = updateCount(persister.run(planDelete(persistentEntity, entity, previousVersion))).intValue();
            checkVersionedDelete(persistentEntity, previousVersion, deleted);
        }
    }

    /**
     * Deletes a batch of unversioned nodes with their relationships in a single query per chunk of identifiers.
     *
     * @param <T> The entity type
     */
    private final class DeleteNodesOperation<T> extends AbstractSyncEntitiesOperations<OperationContext, T, RuntimeException> {
        private final Persister persister;
        private long deleted;

        DeleteNodesOperation(Persister persister, RuntimePersistentEntity<T> entity, List<T> instances) {
            super(persister.context, AbstractGraphRepositoryOperations.this.noCascade, AbstractGraphRepositoryOperations.this.conversionService, entityEventRegistry, entity, instances, false);
            this.persister = persister;
        }

        @Override
        protected void cascadePre(Relation.Cascade cascadeType) {
            // Deleting a node detaches its relationships, there is nothing to cascade
        }

        @Override
        protected void cascadePost(Relation.Cascade cascadeType) {
            // Deleting a node detaches its relationships, there is nothing to cascade
        }

        @Override
        protected void execute() {
            String query = deleteByIdsQuery(persistentEntity);
            if (query == null) {
                throw new IllegalStateException("Batched deletes are not supported");
            }
            for (GraphQuery lookup : planDeleteBatch(persistentEntity, entities, d -> !d.vetoed, d -> d.entity, query)) {
                deleted += updateCount(persister.run(lookup)).longValue();
            }
        }
    }
}
