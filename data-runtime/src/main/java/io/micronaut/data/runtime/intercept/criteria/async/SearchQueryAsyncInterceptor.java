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
package io.micronaut.data.runtime.intercept.criteria.async;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.intercept.RepositoryMethodKey;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery;
import io.micronaut.data.model.jpa.criteria.impl.AbstractCriteriaBuilder;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.search.SearchQuery;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.operations.RepositoryOperations;
import io.micronaut.data.operations.async.AsyncCriteriaRepositoryOperations;
import io.micronaut.data.runtime.intercept.criteria.AbstractPreparedQueryCriteriaRepositoryOperations;
import io.micronaut.data.runtime.intercept.criteria.SearchQuerySupport;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * The asynchronous implementation of {@code search(SearchQuery)}, also backing the Kotlin coroutine
 * variant: the same criteria queries as the blocking interceptor, executed through the async criteria
 * operations.
 *
 * @since 5.3.0
 */
@Internal
public class SearchQueryAsyncInterceptor extends AbstractAsyncSpecificationInterceptor<Object, Object> {

    /**
     * Default constructor.
     *
     * @param operations The operations
     */
    protected SearchQueryAsyncInterceptor(RepositoryOperations operations) {
        super(operations);
    }

    @Override
    public Object intercept(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context) {
        try {
            if (SearchQuerySupport.isCountOperation(context)) {
                return countHits(methodKey, context)
                    .thenApply(number -> convertNumberToReturnType(context, number));
            }
            return search(methodKey, context, getPageable(context));
        } catch (RuntimeException e) {
            // an invalid query completes the future exceptionally rather than throwing from the repository call
            return CompletableFuture.failedFuture(e);
        }
    }

    private CompletableFuture<Long> countHits(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context) {
        SearchQuery searchQuery = SearchQuerySupport.findSearchQuery(context);
        if (searchQuery.isHybrid()) {
            return search(methodKey, context, Pageable.from(0, 1)).thenApply(SearchResults::totalHits);
        }
        Class<Object> rootEntity = getRequiredRootEntity(context);
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        return getAsyncCriteriaRepositoryOperations(methodKey, context, null)
            .findOne(SearchQuerySupport.countCriteriaQuery(SearchQuerySupport.countQuery(cb, rootEntity, searchQuery)))
            .thenApply(count -> count == null ? 0L : count)
            .toCompletableFuture();
    }

    private CompletableFuture<SearchResults<Object>> search(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context, Pageable pageable) {
        SearchQuery searchQuery = SearchQuerySupport.findSearchQuery(context);
        Class<Object> rootEntity = getRequiredRootEntity(context);
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        if (!searchQuery.isHybrid()) {
            return findOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, pageable), pageable);
        }
        RuntimePersistentEntity<Object> persistentEntity = operations.getEntity(rootEntity);
        if (SearchQuerySupport.fusesNatively(operations, searchQuery, persistentEntity)) {
            return findNativelyFused(methodKey, context, cb, rootEntity, searchQuery, pageable)
                .thenApply(fused -> SearchQuerySupport.pageHybrid(fused, searchQuery, pageable))
                .exceptionallyCompose(e -> SearchQuerySupport.nativeFusionUnavailable(operations, e)
                    ? fuseInMemory(methodKey, context, searchQuery, pageable, persistentEntity)
                    : CompletableFuture.failedFuture(e));
        }
        return fuseInMemory(methodKey, context, searchQuery, pageable, persistentEntity);
    }

    /**
     * Runs the natively fused query; a failure to build or render it completes the future exceptionally
     * too, so it falls back to fusing in memory like a failure while it runs.
     */
    private CompletableFuture<SearchResults<Object>> findNativelyFused(RepositoryMethodKey methodKey,
                                                                       MethodInvocationContext<Object, Object> context,
                                                                       AbstractCriteriaBuilder cb,
                                                                       Class<Object> rootEntity,
                                                                       SearchQuery searchQuery,
                                                                       Pageable pageable) {
        try {
            return findOne(methodKey, context, SearchQuerySupport.hybridQuery(cb, rootEntity, searchQuery, pageable), Pageable.UNPAGED);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private CompletableFuture<SearchResults<Object>> fuseInMemory(RepositoryMethodKey methodKey,
                                                                  MethodInvocationContext<Object, Object> context,
                                                                  SearchQuery searchQuery,
                                                                  Pageable pageable,
                                                                  RuntimePersistentEntity<Object> persistentEntity) {
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        Class<Object> rootEntity = getRequiredRootEntity(context);
        Pageable window = SearchQuerySupport.hybridWindow(searchQuery, pageable);
        boolean highlightPage = SearchQuerySupport.highlightsPageOnly(persistentEntity, searchQuery, pageable);
        // both queries are rendered, and the vector property checked, before either runs
        Supplier<CompletableFuture<SearchResults<Object>>> text = prepareFindOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, window, !highlightPage, null), window);
        Supplier<CompletableFuture<SearchResults<Object>>> vector = prepareVectorSearch(methodKey, context, persistentEntity, searchQuery, window);
        // one ranking after the other: in a transaction both share one connection, which cannot run two statements at once
        // a ranking of weight 0 scores no hit, so it does not run unless it supplies the highlights
        boolean runsText = SearchQuerySupport.runsTextRanking(persistentEntity, searchQuery, highlightPage);
        boolean runsVector = SearchQuerySupport.runsVectorRanking(searchQuery);
        CompletableFuture<SearchResults<Object>> textHits = runsText ? text.get() : CompletableFuture.completedFuture(null);
        CompletableFuture<SearchResults<Object>> fused = textHits.thenCompose(t -> (runsVector ? vector.get() : CompletableFuture.<SearchResults<Object>>completedFuture(null))
            .thenApply(v -> SearchQuerySupport.fuse(persistentEntity, t, v, searchQuery, pageable)));
        if (!highlightPage) {
            return fused;
        }
        return fused.thenCompose(page -> {
            if (page.results().isEmpty()) {
                return CompletableFuture.completedFuture(page);
            }
            List<Object> ids = SearchQuerySupport.pageIds(persistentEntity, page);
            Pageable idsPage = Pageable.from(0, ids.size());
            return findOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, idsPage, true, ids), idsPage)
                .thenApply(highlighted -> SearchQuerySupport.withHighlights(persistentEntity, page, highlighted));
        });
    }

    /**
     * Renders the nearest-neighbour query and checks its vector property through
     * {@link SearchQuerySupport#renderVectorQuery}, so only a failure to render it is reported as an
     * unsupported hybrid search; a failure while it runs completes the future unchanged. The query runs
     * when the returned supplier is called.
     */
    private Supplier<CompletableFuture<SearchResults<Object>>> prepareVectorSearch(RepositoryMethodKey methodKey,
                                                                                  MethodInvocationContext<Object, Object> context,
                                                                                  RuntimePersistentEntity<Object> persistentEntity,
                                                                                  SearchQuery searchQuery,
                                                                                  Pageable window) {
        PersistentEntityCriteriaQuery<SearchResults> criteriaQuery = SearchQuerySupport.vectorQuery(SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations), getRequiredRootEntity(context), searchQuery);
        Pageable applied = applyPaginationAndSort(window, criteriaQuery, false);
        AsyncCriteriaRepositoryOperations criteriaOperations = getAsyncCriteriaRepositoryOperations(methodKey, context, applied);
        if (criteriaOperations instanceof AbstractPreparedQueryCriteriaRepositoryOperations preparedOperations) {
            PreparedQuery<Object, SearchResults<Object>> preparedQuery = SearchQuerySupport.renderVectorQuery(preparedOperations, criteriaQuery, persistentEntity, searchQuery, operations);
            return () -> asyncOperations.findOne(preparedQuery).toCompletableFuture().thenApply(SearchQuerySupport::orEmpty);
        }
        SearchQuerySupport.requireVectorProperty(persistentEntity, searchQuery);
        return () -> criteriaOperations.findOne(SearchQuerySupport.resultsQuery(criteriaQuery)).toCompletableFuture().thenApply(SearchQuerySupport::orEmpty);
    }

    /**
     * Renders a query, which runs when the returned supplier is called.
     */
    private Supplier<CompletableFuture<SearchResults<Object>>> prepareFindOne(RepositoryMethodKey methodKey,
                                                                             MethodInvocationContext<Object, Object> context,
                                                                             PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                                                             Pageable pageable) {
        Pageable applied = applyPaginationAndSort(pageable, criteriaQuery, false);
        AsyncCriteriaRepositoryOperations criteriaOperations = getAsyncCriteriaRepositoryOperations(methodKey, context, applied);
        if (criteriaOperations instanceof AbstractPreparedQueryCriteriaRepositoryOperations preparedOperations) {
            PreparedQuery<Object, SearchResults<Object>> preparedQuery = SearchQuerySupport.renderQuery(preparedOperations, criteriaQuery);
            return () -> asyncOperations.findOne(preparedQuery).toCompletableFuture().thenApply(SearchQuerySupport::orEmpty);
        }
        return () -> criteriaOperations.findOne(SearchQuerySupport.resultsQuery(criteriaQuery)).toCompletableFuture().thenApply(SearchQuerySupport::orEmpty);
    }

    private CompletableFuture<SearchResults<Object>> findOne(RepositoryMethodKey methodKey,
                                                             MethodInvocationContext<Object, Object> context,
                                                             PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                                             Pageable pageable) {
        Pageable applied = applyPaginationAndSort(pageable, criteriaQuery, false);
        CompletionStage<SearchResults<Object>> stage = getAsyncCriteriaRepositoryOperations(methodKey, context, applied).findOne(SearchQuerySupport.resultsQuery(criteriaQuery));
        return stage.toCompletableFuture().thenApply(SearchQuerySupport::orEmpty);
    }
}
