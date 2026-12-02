/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.search.document.runtime;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.StoredQuery;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.operations.async.AsyncCapableRepository;
import io.micronaut.data.operations.async.AsyncRepositoryOperations;
import io.micronaut.data.operations.reactive.ReactiveCapableRepository;
import io.micronaut.data.operations.reactive.ReactiveRepositoryOperations;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.runtime.operations.ExecutorAsyncOperations;
import io.micronaut.data.runtime.operations.ExecutorReactiveOperations;
import io.micronaut.data.runtime.operations.ReactorToAsyncOperationsAdaptor;
import io.micronaut.data.runtime.operations.internal.ExecutorServiceResolver;
import io.micronaut.data.runtime.query.MethodContextAwareStoredQueryDecorator;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.query.SearchJson;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.json.JsonMapper;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Named;
import java.io.IOException;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Repository operations over a {@link SearchTransport}. Entities are converted to and from documents
 * with the Micronaut {@link JsonMapper}, so Serde annotations control the document shape. Reactive
 * and async repositories use the {@link AsyncSearchTransport} of the transport, {@link SearchTransport#async()},
 * or else the {@code AsyncSearchTransport} bean of the same name, and run this blocking transport on the IO
 * executor when there is neither.
 *
 * <p>Each store module declares the bean of its own operations type, a subclass created for each transport of
 * that store, so the repositories of two stores with the same name, such as {@code default}, find their own
 * operations.</p>
 *
 * @since 5.3.0
 */
@Internal
public abstract class DefaultDocumentSearchRepositoryOperations extends AbstractDocumentSearchRepositoryOperations
    implements DocumentSearchRepositoryOperations, SearchQueryExecutor, MethodContextAwareStoredQueryDecorator, ReactiveCapableRepository, AsyncCapableRepository {

    private static final String DEFAULT_NAME = "default";
    // the name an @EachBean parameter gets from a primary bean without a name
    private static final String PRIMARY_NAME = "Primary";

    private final String name;
    private final SearchTransport transport;
    private final BeanContext beanContext;
    private final ExecutorServiceResolver executorServiceResolver;
    private final AtomicReference<ReactiveRepositoryOperations> reactiveOperations = new AtomicReference<>();
    private final AtomicReference<AsyncRepositoryOperations> asyncOperations = new AtomicReference<>();

    /**
     * @param name The transport bean name
     * @param transport The transport
     * @param jsonMapper The JSON mapper
     * @param configuration The configuration
     * @param dateTimeProvider The date time provider
     * @param runtimeEntityRegistry The entity registry
     * @param conversionService The conversion service
     * @param attributeConverterRegistry The attribute converter registry
     * @param beanContext The bean context, to find the async transport of the same name
     * @param executorService The IO executor for the blocking fallback of reactive repositories
     */
    protected DefaultDocumentSearchRepositoryOperations(@Nullable String name,
                                              SearchTransport transport,
                                              JsonMapper jsonMapper,
                                              DocumentSearchConfiguration configuration,
                                              DateTimeProvider<Object> dateTimeProvider,
                                              RuntimeEntityRegistry runtimeEntityRegistry,
                                              DataConversionService conversionService,
                                              AttributeConverterRegistry attributeConverterRegistry,
                                              BeanContext beanContext,
                                              @Named("io") @Nullable ExecutorService executorService) {
        super(jsonMapper, configuration, dateTimeProvider, runtimeEntityRegistry, conversionService, attributeConverterRegistry);
        // the transport of an unqualified or a primary client serves the repositories without a name
        this.name = name == null || PRIMARY_NAME.equalsIgnoreCase(name) ? DEFAULT_NAME : name;
        this.transport = transport;
        this.beanContext = beanContext;
        this.executorServiceResolver = new ExecutorServiceResolver(executorService);
    }

    /**
     * Shuts down the thread pool created for the reactive and async repositories when no IO executor
     * was configured; a configured executor is left to its owner.
     */
    @PreDestroy
    public void close() {
        executorServiceResolver.close();
    }

    @Override
    public SearchTransport getTransport() {
        return transport;
    }

    @Override
    public String getIndexName(Class<?> entityType) {
        return indexName(runtimeEntityRegistry.getEntity(entityType));
    }

    @Override
    public <E, R> StoredQuery<E, R> decorate(MethodInvocationContext<?, ?> context, StoredQuery<E, R> storedQuery) {
        RuntimePersistentEntity<E> entity = runtimeEntityRegistry.getEntity(storedQuery.getRootEntity());
        return new DocumentStoredQuery<>(storedQuery, entity, conversionService, jsonMapper);
    }

    // ---------- reactive and async

    @Override
    public ReactiveRepositoryOperations reactive() {
        // created on first use: the reactive bean of the same name is looked up after this bean exists
        return reactiveOperations.updateAndGet(current -> current != null ? current : createReactive());
    }

    private ReactiveRepositoryOperations createReactive() {
        // the transport's own async peer talks to the same cluster; a bean of the same name serves a custom store
        AsyncSearchTransport asyncTransport = transport.async();
        if (asyncTransport == null) {
            asyncTransport = beanContext.findBean(AsyncSearchTransport.class, Qualifiers.byName(name)).orElse(null);
        }
        return asyncTransport != null
            ? new DefaultDocumentSearchReactiveRepositoryOperations(asyncTransport, jsonMapper, configuration, dateTimeProvider,
                runtimeEntityRegistry, conversionService, attributeConverterRegistry)
            : new ExecutorReactiveOperations(this, executorServiceResolver.get(), conversionService);
    }

    /**
     * @return The name of the transport, {@code default} for an unqualified one, which the repositories of the store
     * select with their annotation value
     */
    public final String getName() {
        return name;
    }

    @Override
    public AsyncRepositoryOperations async() {
        return asyncOperations.updateAndGet(current -> current != null ? current : createAsync());
    }

    private AsyncRepositoryOperations createAsync() {
        return reactive() instanceof DefaultDocumentSearchReactiveRepositoryOperations reactor
            ? new ReactorToAsyncOperationsAdaptor(reactor, executorServiceResolver.get())
            : new ExecutorAsyncOperations(this, executorServiceResolver.get());
    }

    // ---------- raw bodies

    @Override
    public <T> SearchResults<T> search(Class<T> entityType, String body, Map<String, ?> parameters) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(entityType);
        Map<String, Object> request = parseSearchBody(body, parameters);
        // totalHits is exact, as for a SearchResults method, unless the body asks otherwise
        request.putIfAbsent("track_total_hits", true);
        return toSearchResults(transport.search(indexName(entity), searchJson(request, entity)), entity, null);
    }

    @Override
    public <T> List<T> find(Class<T> entityType, String body, Map<String, ?> parameters) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(entityType);
        return search(parseSearchBody(body, parameters), entity, null);
    }

    @Override
    public long count(Class<?> entityType, String body, Map<String, ?> parameters) {
        RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(entityType);
        return transport.count(indexName(entity), queryOnly(parseBody(body, parameters)));
    }

    /** A search body with the max-results ceiling as its size when it declares none, as for an unpaged query method. */
    private Map<String, Object> parseSearchBody(String body, Map<String, ?> parameters) {
        Map<String, Object> request = parseBody(body, parameters);
        request.putIfAbsent("size", configuration.getMaxResults());
        return request;
    }

    private Map<String, Object> parseBody(String body, Map<String, ?> parameters) {
        Map<String, Object> parsed;
        try {
            parsed = Objects.requireNonNull(jsonMapper.readValue(body, Argument.mapOf(String.class, Object.class)), "body");
        } catch (IOException e) {
            throw new DataAccessException("Cannot parse the search request body: " + e.getMessage(), e);
        }
        return DocumentStoredQuery.bindNamed(parsed, parameters, jsonMapper);
    }

    // ---------- reads

    @Override
    @Nullable
    public <T, R> R findOne(PreparedQuery<T, R> preparedQuery) {
        DocumentStoredQuery<T, R> storedQuery = storedQuery(preparedQuery);
        if (storedQuery.isCount()) {
            Map<String, Object> countBody = body(preparedQuery, storedQuery);
            String index = indexName(storedQuery.getPersistentEntity());
            long count = hasMinScoreCountBody(countBody)
                ? transport.search(index, countWithMinScoreBody(countBody)).total()
                : transport.count(index, queryOnly(countBody));
            // the result type is the count's own type; the result argument is the method's return type, a Page for
            // the count query of a paged criteria method
            return conversionService.convertRequired(count, preparedQuery.getResultType());
        }
        Map<String, Object> body = body(preparedQuery, storedQuery);
        RuntimePersistentEntity<T> entity = storedQuery.getPersistentEntity();
        Class<R> resultType = preparedQuery.getResultType();
        if (isSearchResultsType(resultType)) {
            applyPageable(body, preparedQuery, entity);
            // totalHits is exact, not capped at the result window
            body.put("track_total_hits", true);
            SearchTransport.SearchHits hits = transport.search(indexName(entity), searchJson(body, entity));
            return (R) (resultType == SearchResults.class ? toSearchResults(hits, entity, preparedQuery) : toVectorSearchResults(hits, entity, preparedQuery));
        }
        boolean checkUnique = applySingleResult(body, preparedQuery, entity);
        return singleResult(search(body, entity, preparedQuery), checkUnique, preparedQuery);
    }

    @Override
    public <T> boolean exists(PreparedQuery<T, Boolean> preparedQuery) {
        DocumentStoredQuery<T, Boolean> storedQuery = storedQuery(preparedQuery);
        Map<String, Object> countBody = body(preparedQuery, storedQuery);
        String index = indexName(storedQuery.getPersistentEntity());
        long count = hasMinScoreCountBody(countBody)
            ? transport.search(index, countWithMinScoreBody(countBody)).total()
            : transport.count(index, queryOnly(countBody));
        return count > 0;
    }

    @Override
    public <T> Iterable<T> findAll(PagedQuery<T> query) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(query.getRootEntity());
        Map<String, Object> body = matchAll();
        applyPageable(body, query, entity);
        return search(body, entity, null);
    }

    @Override
    public <T> long count(PagedQuery<T> pagedQuery) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(pagedQuery.getRootEntity());
        return transport.count(indexName(entity), SearchJson.write(matchAll()));
    }

    @Override
    public <T, R> Iterable<R> findAll(PreparedQuery<T, R> preparedQuery) {
        DocumentStoredQuery<T, R> storedQuery = storedQuery(preparedQuery);
        if (storedQuery.isCount() || isSearchResultsType(preparedQuery.getResultType())) {
            // A count or a SearchResults is one value built from the whole response
            R result = findOne(preparedQuery);
            return result == null ? List.of() : List.of(result);
        }
        Map<String, Object> body = body(preparedQuery, storedQuery);
        RuntimePersistentEntity<T> entity = storedQuery.getPersistentEntity();
        applyPageable(body, preparedQuery, entity);
        return search(body, entity, preparedQuery);
    }

    @Override
    public <T, R> Stream<R> findStream(PreparedQuery<T, R> preparedQuery) {
        return ((List<R>) findAll(preparedQuery)).stream();
    }

    @Override
    public <T> Stream<T> findStream(PagedQuery<T> query) {
        return ((List<T>) findAll(query)).stream();
    }

    @Override
    public <R> Page<R> findPage(PagedQuery<R> query) {
        RuntimePersistentEntity<R> entity = runtimeEntityRegistry.getEntity(query.getRootEntity());
        PreparedQuery<R, R> preparedQuery = query instanceof PreparedQuery<?, ?> pq ? (PreparedQuery<R, R>) pq : null;
        SearchTransport.SearchHits hits = transport.search(indexName(entity), searchJson(pagedBody(query, entity), entity));
        return toPage(hits, query, entity, preparedQuery);
    }

    // ---------- writes

    @Override
    public <T> T persist(InsertOperation<T> operation) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(operation.getRootEntity());
        return persistOne(operation.getEntity(), entity, replacesExisting(operation.getAnnotationMetadata()));
    }

    @Override
    public <T> Iterable<T> persistAll(InsertBatchOperation<T> operation) {
        WriteBatch<T> batch = persistBatch(operation, runtimeEntityRegistry.getEntity(operation.getRootEntity()), replacesExisting(operation.getAnnotationMetadata()));
        List<List<SearchTransport.BulkDocument>> requests = batch.requests();
        for (int i = 0; i < requests.size(); i++) {
            List<String> ids;
            try {
                ids = transport.bulkIndex(batch.index(), requests.get(i), configuration.getRefresh());
            } catch (DataAccessException e) {
                BulkIndexException partial = BulkResponses.partialFailure(e);
                if (partial != null) {
                    // a bulk request is not atomic: the written entities still get their ids and events
                    batch.written(i, partial.getIds());
                }
                throw e;
            }
            batch.written(i, ids);
        }
        return batch.results();
    }

    @Override
    public <T> T update(UpdateOperation<T> operation) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(operation.getRootEntity());
        return updateOne(operation.getEntity(), entity);
    }

    @Override
    public <T> Iterable<T> updateAll(UpdateBatchOperation<T> operation) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(operation.getRootEntity());
        WriteBatch<T> batch = updateBatch(operation, entity);
        String versionField = versionField(entity);
        List<List<SearchTransport.BulkDocument>> requests = batch.requests();
        // one bulk request, refreshed once, per bulk-size entities rather than one request per entity
        for (int i = 0; i < requests.size(); i++) {
            List<@Nullable String> ids;
            try {
                ids = transport.bulkUpdate(batch.index(), requests.get(i), versionField, configuration.getRefresh());
            } catch (DataAccessException e) {
                BulkIndexException partial = BulkResponses.partialFailure(e);
                if (partial != null) {
                    // a bulk request is not atomic: the updated entities still get their events
                    batch.written(i, partial.getIds());
                }
                throw e;
            }
            batch.written(i, ids);
        }
        return batch.results();
    }

    @Override
    public Optional<Number> executeUpdate(PreparedQuery<?, Number> preparedQuery) {
        return deleteByQuery(preparedQuery);
    }

    private <T> Optional<Number> deleteByQuery(PreparedQuery<T, Number> preparedQuery) {
        DocumentStoredQuery<T, Number> storedQuery = deleteStoredQuery(preparedQuery);
        long deleted = transport.deleteByQuery(indexName(storedQuery.getPersistentEntity()), queryOnly(body(preparedQuery, storedQuery)), configuration.getRefresh());
        return Optional.of(deleted);
    }

    @Override
    @Nullable
    public <T> T findOne(Class<T> type, Object id) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(type);
        SearchTransport.SearchHit hit = transport.getHit(indexName(entity), idString(id));
        if (hit == null) {
            return null;
        }
        return toEntity(hit, entity, null);
    }

    @Override
    public <T> int delete(DeleteOperation<T> operation) {
        RuntimePersistentEntity<T> entity = runtimeEntityRegistry.getEntity(operation.getRootEntity());
        return deleteOne(operation.getEntity(), entity) ? 1 : 0;
    }

    @Override
    public <T> Optional<Number> deleteAll(DeleteBatchOperation<T> operation) {
        DeleteBatch<T> batch = deleteBatch(operation, runtimeEntityRegistry.getEntity(operation.getRootEntity()));
        List<List<SearchTransport.BulkDelete>> requests = batch.requests();
        for (int i = 0; i < requests.size(); i++) {
            List<Boolean> deleted;
            try {
                deleted = transport.bulkDelete(batch.index(), requests.get(i), configuration.getRefresh());
            } catch (DataAccessException e) {
                BulkIndexException partial = BulkResponses.partialFailure(e);
                if (partial != null) {
                    // a bulk request is not atomic: the deleted entities still get their events
                    batch.removedIds(i, partial.getIds());
                }
                throw e;
            }
            batch.removed(i, deleted);
        }
        return Optional.of(batch.deleted());
    }

    // ---------- helpers

    private <T> T persistOne(T value, RuntimePersistentEntity<T> entity, boolean replace) {
        T current = prePersist(value, entity);
        if (current == null) {
            return value;
        }
        Long version = persistVersion(current, entity);
        // a create-only write, so saving an entity with the id of an existing document fails instead of
        // replacing it; a versioned entity relies on the external version instead
        String documentId = version == null && !replace
            ? transport.create(indexName(entity), documentId(current, entity), toDocument(current, entity), configuration.getRefresh())
            : transport.index(indexName(entity), documentId(current, entity), toDocument(current, entity), version, configuration.getRefresh());
        return postPersist(current, entity, documentId);
    }

    private <T> T updateOne(T value, RuntimePersistentEntity<T> entity) {
        Long expectedVersion = deleteVersion(value, entity);
        if (entity.hasVersion() && expectedVersion == null) {
            throw new OptimisticLockException("Cannot update an entity of " + entity.getName() + " without a version");
        }
        T current = preUpdate(value, entity);
        if (current == null) {
            return value;
        }
        String versionField = versionField(entity);
        String id = documentId(current, entity);
        List<@Nullable String> ids = transport.bulkUpdate(indexName(entity),
            List.of(new SearchTransport.BulkDocument(id, toDocument(current, entity), expectedVersion, false)),
            versionField, configuration.getRefresh());
        if (versionField == null && ids.get(0) == null) {
            // an unversioned update does not create a document the store does not hold
            return current;
        }
        return postUpdate(current, entity);
    }

    private <T> boolean deleteOne(T value, RuntimePersistentEntity<T> entity) {
        // the version as read: the pre-remove event increments it
        Long version = deleteVersion(value, entity);
        Removal<T> removal = preRemove(value, entity);
        if (removal == null) {
            return false;
        }
        boolean deleted = transport.delete(indexName(entity), removal.id(), version, configuration.getRefresh());
        if (deleted) {
            postRemove(removal.entity(), entity);
        }
        return deleted;
    }

    private <T, R> List<R> search(Map<String, Object> body, RuntimePersistentEntity<T> entity, @Nullable PreparedQuery<T, R> preparedQuery) {
        return toEntities(transport.search(indexName(entity), searchJson(body, entity)), entity, preparedQuery);
    }
}
