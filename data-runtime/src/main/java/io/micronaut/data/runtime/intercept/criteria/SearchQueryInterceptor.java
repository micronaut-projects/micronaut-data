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
package io.micronaut.data.runtime.intercept.criteria;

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
import io.micronaut.data.operations.CriteriaRepositoryOperations;
import io.micronaut.data.operations.RepositoryOperations;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/**
 * Implementation of {@code search(SearchQuery)} and {@code search(SearchQuery, Pageable)} of
 * {@link io.micronaut.data.repository.SearchRepository}: builds a criteria query with a text match over the
 * query's fields, projects the relevance score and executes it through the repository's query builder,
 * so every store that renders {@link io.micronaut.data.model.jpa.criteria.impl.predicate.TextMatchPredicate}
 * supports it. A hybrid query additionally runs the nearest-neighbour query of its vector and fuses
 * both rankings with reciprocal rank fusion.
 *
 * @since 5.3.0
 */
@Internal
public class SearchQueryInterceptor extends AbstractSpecificationInterceptor<Object, Object> {

    /**
     * Default constructor.
     *
     * @param operations The operations
     */
    protected SearchQueryInterceptor(RepositoryOperations operations) {
        super(operations);
    }

    @Override
    public Object intercept(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context) {
        if (SearchQuerySupport.isCountOperation(context)) {
            long count = countHits(methodKey, context);
            Class<Object> returnType = context.getReturnType().getType();
            if (returnType.isInstance(count)) {
                return count;
            }
            return operations.getConversionService().convertRequired(count, context.getReturnType().asArgument());
        }
        return search(methodKey, context, getPageable(context));
    }

    private long countHits(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context) {
        SearchQuery searchQuery = SearchQuerySupport.findSearchQuery(context);
        if (searchQuery.isHybrid()) {
            return search(methodKey, context, Pageable.from(0, 1)).totalHits();
        }
        Class<Object> rootEntity = getRequiredRootEntity(context);
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        Long count = getCriteriaRepositoryOperations(methodKey, context, null)
            .findOne(SearchQuerySupport.countCriteriaQuery(SearchQuerySupport.countQuery(cb, rootEntity, searchQuery)));
        return count == null ? 0L : count;
    }

    private SearchResults<Object> search(RepositoryMethodKey methodKey, MethodInvocationContext<Object, Object> context, Pageable pageable) {
        SearchQuery searchQuery = SearchQuerySupport.findSearchQuery(context);
        Class<Object> rootEntity = getRequiredRootEntity(context);
        AbstractCriteriaBuilder cb = SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations);
        if (!searchQuery.isHybrid()) {
            return SearchQuerySupport.orEmpty(findOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, pageable), pageable));
        }
        if (SearchQuerySupport.fusesNatively(operations, searchQuery, operations.getEntity(rootEntity))) {
            try {
                SearchResults<Object> fused = findOne(methodKey, context, SearchQuerySupport.hybridQuery(cb, rootEntity, searchQuery, pageable), Pageable.UNPAGED);
                return SearchQuerySupport.pageHybrid(fused, searchQuery, pageable);
            } catch (RuntimeException e) {
                if (!SearchQuerySupport.nativeFusionUnavailable(operations, e)) {
                    throw e;
                }
            }
        }
        Pageable window = SearchQuerySupport.hybridWindow(searchQuery, pageable);
        RuntimePersistentEntity<Object> persistentEntity = operations.getEntity(rootEntity);
        boolean highlightPage = SearchQuerySupport.highlightsPageOnly(persistentEntity, searchQuery, pageable);
        // both queries are rendered, and the vector property checked, before either runs
        Supplier<SearchResults<Object>> text = prepareFindOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, window, !highlightPage, null), window);
        Supplier<SearchResults<Object>> vector = prepareVectorSearch(methodKey, context, persistentEntity, searchQuery, window);
        // a ranking of weight 0 scores no hit, so it does not run unless it supplies the highlights
        SearchResults<Object> textHits = SearchQuerySupport.runsTextRanking(persistentEntity, searchQuery, highlightPage) ? text.get() : null;
        SearchResults<Object> vectorHits = SearchQuerySupport.runsVectorRanking(searchQuery) ? vector.get() : null;
        SearchResults<Object> fused = SearchQuerySupport.fuse(persistentEntity, textHits, vectorHits, searchQuery, pageable);
        if (!highlightPage || fused.results().isEmpty()) {
            return fused;
        }
        List<Object> ids = SearchQuerySupport.pageIds(persistentEntity, fused);
        Pageable idsPage = Pageable.from(0, ids.size());
        SearchResults<Object> highlighted = findOne(methodKey, context, SearchQuerySupport.textQuery(cb, rootEntity, searchQuery, idsPage, true, ids), idsPage);
        return SearchQuerySupport.withHighlights(persistentEntity, fused, highlighted);
    }

    /**
     * Renders the nearest-neighbour query and checks its vector property through
     * {@link SearchQuerySupport#renderVectorQuery}, so only a failure to render it is reported as an
     * unsupported hybrid search. The query runs when the returned supplier is called.
     */
    private Supplier<SearchResults<Object>> prepareVectorSearch(RepositoryMethodKey methodKey,
                                                               MethodInvocationContext<Object, Object> context,
                                                               RuntimePersistentEntity<Object> persistentEntity,
                                                               SearchQuery searchQuery,
                                                               Pageable window) {
        PersistentEntityCriteriaQuery<SearchResults> criteriaQuery = SearchQuerySupport.vectorQuery(SearchQuerySupport.criteriaBuilder(criteriaBuilder, operations), getRequiredRootEntity(context), searchQuery);
        Pageable applied = applyPaginationAndSort(window, criteriaQuery, false);
        CriteriaRepositoryOperations criteriaOperations = getCriteriaRepositoryOperations(methodKey, context, applied);
        if (criteriaOperations instanceof AbstractPreparedQueryCriteriaRepositoryOperations preparedOperations) {
            PreparedQuery<Object, SearchResults<Object>> preparedQuery = SearchQuerySupport.renderVectorQuery(preparedOperations, criteriaQuery, persistentEntity, searchQuery, operations);
            return () -> operations.findOne(preparedQuery);
        }
        SearchQuerySupport.requireVectorProperty(persistentEntity, searchQuery);
        return () -> criteriaOperations.findOne(SearchQuerySupport.resultsQuery(criteriaQuery));
    }

    /**
     * Renders a query, which runs when the returned supplier is called.
     */
    private Supplier<SearchResults<Object>> prepareFindOne(RepositoryMethodKey methodKey,
                                                          MethodInvocationContext<Object, Object> context,
                                                          PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                                          Pageable pageable) {
        Pageable applied = applyPaginationAndSort(pageable, criteriaQuery, false);
        CriteriaRepositoryOperations criteriaOperations = getCriteriaRepositoryOperations(methodKey, context, applied);
        if (criteriaOperations instanceof AbstractPreparedQueryCriteriaRepositoryOperations preparedOperations) {
            PreparedQuery<Object, SearchResults<Object>> preparedQuery = SearchQuerySupport.renderQuery(preparedOperations, criteriaQuery);
            return () -> operations.findOne(preparedQuery);
        }
        return () -> criteriaOperations.findOne(SearchQuerySupport.resultsQuery(criteriaQuery));
    }

    @Nullable
    private SearchResults<Object> findOne(RepositoryMethodKey methodKey,
                                          MethodInvocationContext<Object, Object> context,
                                          PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                          Pageable pageable) {
        pageable = applyPaginationAndSort(pageable, criteriaQuery, false);
        return getCriteriaRepositoryOperations(methodKey, context, pageable).findOne(criteriaQuery);
    }
}
