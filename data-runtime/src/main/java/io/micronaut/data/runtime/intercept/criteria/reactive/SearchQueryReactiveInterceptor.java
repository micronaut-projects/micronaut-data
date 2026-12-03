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
package io.micronaut.data.runtime.intercept.criteria.reactive;

import io.micronaut.aop.MethodInvocationContext;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.async.publisher.Publishers;
import io.micronaut.data.intercept.RepositoryMethodKey;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery;
import io.micronaut.data.model.jpa.criteria.impl.AbstractCriteriaBuilder;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.search.SearchQuery;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.operations.RepositoryOperations;
import io.micronaut.core.type.Argument;
import io.micronaut.data.operations.reactive.ReactiveCriteriaRepositoryOperations;
import io.micronaut.data.runtime.intercept.criteria.AbstractPreparedQueryCriteriaRepositoryOperations;
import io.micronaut.data.runtime.intercept.criteria.SearchQuerySupport;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Optional;

/**
 * The reactive implementation of {@code search(SearchQuery)}: the same criteria queries as the blocking
 * interceptor, executed through the reactive criteria operations, with the hybrid rankings fused once
 * both have arrived.
 *
 * @since 5.3.0
 */
@Internal
public class SearchQueryReactiveInterceptor extends AbstractReactiveSpecificationInterceptor<Object, Object> {

    private static final Mono<SearchResults<Object>> EMPTY_RESULTS = Mono.just(SearchResults.of(List.of()));

    /**
     * Default constructor.
     *
     * @param operations The operations
     */
    protected SearchQueryReactiveInterceptor(RepositoryOperations operations) {
        super(operations);
    }

    @Override
    public Object intercept(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context) {
        // deferred, so an invalid query is an error signal rather than a throw from the repository call
        if (SearchQuerySupport.isCountOperation(context)) {
            Mono<?> count = Mono.defer(() -> countHits(methodKey, context));
            // the count is a Long: emit it as the declared element type, such as the Integer of Mono<Integer>
            Optional<Argument<?>> element = context.getReturnType().getFirstTypeVariable();
            if (element.isPresent() && !element.get().getType().isAssignableFrom(Long.class)) {
                Argument<?> type = element.get();
                count = count.map(number -> conversionService.convertRequired(number, type));
            }
            return Publishers.convertPublisher(conversionService, count, context.getReturnType().getType());
        }
        Mono<SearchResults<Object>> results = Mono.defer(() -> search(methodKey, context, getPageable(context)));
        return Publishers.convertPublisher(conversionService, results, context.getReturnType().getType());
    }

    private Mono<Long> countHits(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context) {
        SearchQuery searchQuery = SearchQuerySupport.findSearchQuery(context);
        if (searchQuery.isHybrid()) {
            return search(methodKey, context, Pageable.from(0, 1)).map(SearchResults::totalHits);
        }
        Class<Object> rootEntity = getRequiredRootEntity(context);
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        return Mono.from(getReactiveCriteriaOperations(methodKey, context, null)
            .findAll(SearchQuerySupport.countCriteriaQuery(SearchQuerySupport.countQuery(cb, rootEntity, searchQuery))))
            .defaultIfEmpty(0L);
    }

    private Mono<SearchResults<Object>> search(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context, Pageable pageable) {
        SearchQuery searchQuery = SearchQuerySupport.findSearchQuery(context);
        Class<Object> rootEntity = getRequiredRootEntity(context);
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        if (!searchQuery.isHybrid()) {
            return findOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, pageable), pageable);
        }
        Mono<SearchResults<Object>> inMemory = Mono.defer(() -> fuseInMemory(methodKey, context, searchQuery, pageable));
        if (SearchQuerySupport.fusesNatively(operations, searchQuery, operations.getEntity(rootEntity))) {
            // deferred, so a failure to build or render the fused query falls back like a failure while it runs
            return Mono.defer(() -> findOne(methodKey, context, SearchQuerySupport.hybridQuery(cb, rootEntity, searchQuery, pageable), Pageable.UNPAGED))
                .map(fused -> SearchQuerySupport.pageHybrid(fused, searchQuery, pageable))
                .onErrorResume(e -> SearchQuerySupport.nativeFusionUnavailable(operations, e), e -> inMemory);
        }
        return inMemory;
    }

    private Mono<SearchResults<Object>> fuseInMemory(RepositoryMethodKey methodKey,
                                                     MethodInvocationContext<Object, Object> context,
                                                     SearchQuery searchQuery,
                                                     Pageable pageable) {
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        Class<Object> rootEntity = getRequiredRootEntity(context);
        Pageable window = SearchQuerySupport.hybridWindow(searchQuery, pageable);
        RuntimePersistentEntity<Object> persistentEntity = operations.getEntity(rootEntity);
        boolean highlightPage = SearchQuerySupport.highlightsPageOnly(persistentEntity, searchQuery, pageable);
        // both queries are rendered, and the vector property checked, before either runs
        Mono<SearchResults<Object>> text = prepareFindOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, window, !highlightPage, null), window);
        Mono<SearchResults<Object>> vector = prepareVectorSearch(methodKey, context, persistentEntity, searchQuery, window);
        // one ranking after the other: in a transaction both share one connection, which cannot run two statements at once
        // a ranking of weight 0 scores no hit, so it does not run unless it supplies the highlights
        Mono<SearchResults<Object>> textHits = SearchQuerySupport.runsTextRanking(persistentEntity, searchQuery, highlightPage) ? text : EMPTY_RESULTS;
        Mono<SearchResults<Object>> vectorHits = SearchQuerySupport.runsVectorRanking(searchQuery) ? vector : EMPTY_RESULTS;
        Mono<SearchResults<Object>> fused = textHits.flatMap(t -> vectorHits.map(v -> SearchQuerySupport.fuse(persistentEntity, t, v, searchQuery, pageable)));
        if (!highlightPage) {
            return fused;
        }
        return fused.flatMap(page -> {
            if (page.results().isEmpty()) {
                return Mono.just(page);
            }
            List<Object> ids = SearchQuerySupport.pageIds(persistentEntity, page);
            Pageable idsPage = Pageable.from(0, ids.size());
            return findOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, idsPage, true, ids), idsPage)
                .map(highlighted -> SearchQuerySupport.withHighlights(persistentEntity, page, highlighted));
        });
    }

    /**
     * Renders the nearest-neighbour query and checks its vector property through
     * {@link SearchQuerySupport#renderVectorQuery}, so only a failure to render it is reported as an
     * unsupported hybrid search; a failure while it runs is signalled unchanged. The query runs when the
     * returned publisher is subscribed to.
     */
    private Mono<SearchResults<Object>> prepareVectorSearch(RepositoryMethodKey methodKey,
                                                            MethodInvocationContext<Object, Object> context,
                                                            RuntimePersistentEntity<Object> persistentEntity,
                                                            SearchQuery searchQuery,
                                                            Pageable window) {
        PersistentEntityCriteriaQuery<SearchResults> criteriaQuery = SearchQuerySupport.vectorQuery(SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations), getRequiredRootEntity(context), searchQuery);
        Pageable applied = applyPaginationAndSort(window, criteriaQuery, false);
        ReactiveCriteriaRepositoryOperations criteriaOperations = getReactiveCriteriaOperations(methodKey, context, applied);
        if (criteriaOperations instanceof AbstractPreparedQueryCriteriaRepositoryOperations preparedOperations) {
            PreparedQuery<Object, SearchResults<Object>> preparedQuery = SearchQuerySupport.renderVectorQuery(preparedOperations, criteriaQuery, persistentEntity, searchQuery, operations);
            return Mono.defer(() -> Mono.from(reactiveOperations.findOne(preparedQuery))).defaultIfEmpty(SearchQuerySupport.orEmpty(null));
        }
        SearchQuerySupport.requireVectorProperty(persistentEntity, searchQuery);
        return Mono.defer(() -> Mono.from(criteriaOperations.findOne(SearchQuerySupport.resultsQuery(criteriaQuery)))).defaultIfEmpty(SearchQuerySupport.orEmpty(null));
    }

    /**
     * Renders a query, which runs when the returned publisher is subscribed to.
     */
    private Mono<SearchResults<Object>> prepareFindOne(RepositoryMethodKey methodKey,
                                                       MethodInvocationContext<Object, Object> context,
                                                       PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                                       Pageable pageable) {
        Pageable applied = applyPaginationAndSort(pageable, criteriaQuery, false);
        ReactiveCriteriaRepositoryOperations criteriaOperations = getReactiveCriteriaOperations(methodKey, context, applied);
        if (criteriaOperations instanceof AbstractPreparedQueryCriteriaRepositoryOperations preparedOperations) {
            PreparedQuery<Object, SearchResults<Object>> preparedQuery = SearchQuerySupport.renderQuery(preparedOperations, criteriaQuery);
            return Mono.defer(() -> Mono.from(reactiveOperations.findOne(preparedQuery))).defaultIfEmpty(SearchQuerySupport.orEmpty(null));
        }
        return Mono.defer(() -> Mono.from(criteriaOperations.findOne(SearchQuerySupport.resultsQuery(criteriaQuery)))).defaultIfEmpty(SearchQuerySupport.orEmpty(null));
    }

    private Mono<SearchResults<Object>> findOne(RepositoryMethodKey methodKey,
                                                MethodInvocationContext<Object, Object> context,
                                                PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                                Pageable pageable) {
        Pageable applied = applyPaginationAndSort(pageable, criteriaQuery, false);
        return Mono.from(getReactiveCriteriaOperations(methodKey, context, applied).findOne(SearchQuerySupport.resultsQuery(criteriaQuery)))
            .defaultIfEmpty(SearchQuerySupport.orEmpty(null));
    }
}
