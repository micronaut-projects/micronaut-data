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
package io.micronaut.data.processor.visitors.finders;

import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.annotation.Join;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery;
import io.micronaut.data.model.search.SearchQuery;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.processor.visitors.MethodMatchContext;
import io.micronaut.data.processor.visitors.finders.criteria.QueryCriteriaMethodMatch;
import io.micronaut.data.repository.SearchRepository;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.ParameterElement;
import io.micronaut.inject.processing.ProcessingException;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Matches the {@link SearchRepository} methods {@code search(String)}, {@code search(String, Pageable)}
 * and {@code countHits(String)}, implementing them as if they were named {@code searchBySearch} and
 * {@code countBySearch}: a text match over every {@code @SearchField} property ordered by relevance. A
 * {@code search(String)} method that does not return {@code SearchResults} is left to the finder matchers
 * when the entity is not {@link Searchable}, as {@code search} is a finder prefix as well.
 * {@code search(SearchQuery)} and {@code search(SearchQuery, Pageable)} build their query at runtime
 * through {@code SearchQueryInterceptor}, or its reactive and async variants for a {@code Publisher},
 * future or Kotlin coroutine return type.
 *
 * @since 5.3.0
 */
@Internal
public final class SearchRepositoryMethodMatcher implements MethodMatcher {

    private static final String SEARCH = "search";
    private static final String COUNT_HITS = "countHits";
    private static final String SEARCH_QUERY_INTERCEPTOR = "io.micronaut.data.runtime.intercept.criteria.SearchQueryInterceptor";
    private static final String SEARCH_QUERY_REACTIVE_INTERCEPTOR = "io.micronaut.data.runtime.intercept.criteria.reactive.SearchQueryReactiveInterceptor";
    private static final String SEARCH_QUERY_ASYNC_INTERCEPTOR = "io.micronaut.data.runtime.intercept.criteria.async.SearchQueryAsyncInterceptor";

    @Override
    public int getOrder() {
        return DEFAULT_POSITION - 200;
    }

    @Override
    @Nullable
    public MethodMatch match(MethodMatchContext matchContext) {
        String methodName = matchContext.getMethodElement().getName();
        if (!SEARCH.equals(methodName) && !COUNT_HITS.equals(methodName)) {
            return null;
        }
        List<ParameterElement> parameters = matchContext.getParametersNotInRole();
        if (parameters.size() != 1) {
            return null;
        }
        boolean searchQuery = parameters.get(0).getType().isAssignable(SearchQuery.class);
        if (!searchQuery && !parameters.get(0).getType().isAssignable(String.class)) {
            return null;
        }
        if (!matchContext.hasRootEntity()) {
            throw new ProcessingException(matchContext.getMethodElement(), "Repository does not have a well-defined primary entity type");
        }
        if (SEARCH.equals(methodName)) {
            return matchSearch(matchContext, searchQuery);
        }
        if (!TypeUtils.isValidCountReturnType(matchContext)) {
            return null;
        }
        if (searchQuery) {
            return matchSearchCountHits(matchContext);
        }
        return matchCountHits();
    }

    /**
     * Matches {@code search(String)} as a derived query and {@code search(SearchQuery)} as a runtime query,
     * for a plain, reactive, future or coroutine {@link SearchResults} return type.
     */
    @Nullable
    private static MethodMatch matchSearch(MethodMatchContext matchContext, boolean searchQuery) {
        ClassElement resultType = producedResultType(matchContext);
        if (resultType == null || !resultType.getName().equals(SearchResults.class.getName())) {
            if (!searchQuery && !matchContext.getRootEntity().hasAnnotation(Searchable.class)) {
                // search is a finder prefix too: search(String name) of a plain entity finds by the name property
                return null;
            }
            throw new ProcessingException(matchContext.getMethodElement(), "A search(" + (searchQuery ? "SearchQuery" : "String")
                + ") method must return SearchResults<" + matchContext.getRootEntity().getSimpleName()
                + ">, optionally inside a reactive type, a CompletionStage or a suspend function, but returns " + matchContext.getReturnType().getName());
        }
        if (searchQuery) {
            String interceptor = searchQueryInterceptor(matchContext);
            return mc -> new MethodMatchInfo(
                DataMethod.OperationType.QUERY,
                resultType,
                FindersUtils.getInterceptorElement(matchContext, interceptor)
            );
        }
        return new QueryCriteriaMethodMatch(List.of(
            new MethodNameParser.Match(QueryMatchId.PREFIX, SEARCH),
            new MethodNameParser.Match(QueryMatchId.PREDICATE, TextSearchSupport.KEYWORD)
        ));
    }

    /**
     * @return The type the method produces: the coroutine result, the publisher or future element, or the return type
     */
    @Nullable
    private static ClassElement producedResultType(MethodMatchContext matchContext) {
        ClassElement returnType = matchContext.getReturnType();
        if (matchContext.getMethodElement().isSuspend()) {
            return TypeUtils.getKotlinCoroutineProducedType(matchContext.getMethodElement());
        }
        if (TypeUtils.isReactiveOrFuture(returnType)) {
            return returnType.getFirstTypeArgument().orElse(returnType);
        }
        return returnType;
    }

    private static String searchQueryInterceptor(MethodMatchContext matchContext) {
        if (FindersUtils.isFutureType(matchContext.getMethodElement(), matchContext.getReturnType())) {
            return SEARCH_QUERY_ASYNC_INTERCEPTOR;
        }
        if (FindersUtils.isReactiveType(matchContext.getReturnType())) {
            return SEARCH_QUERY_REACTIVE_INTERCEPTOR;
        }
        return SEARCH_QUERY_INTERCEPTOR;
    }

    private static MethodMatch matchSearchCountHits(MethodMatchContext matchContext) {
        String interceptor = searchQueryInterceptor(matchContext);
        ClassElement produced = producedResultType(matchContext);
        ClassElement resultType = produced != null ? produced : matchContext.getReturnType();
        return mc -> new MethodMatchInfo(
            DataMethod.OperationType.COUNT,
            resultType,
            FindersUtils.getInterceptorElement(matchContext, interceptor)
        );
    }

    private static MethodMatch matchCountHits() {
        return new QueryCriteriaMethodMatch(List.of(
            new MethodNameParser.Match(QueryMatchId.PREFIX, "count"),
            new MethodNameParser.Match(QueryMatchId.PREDICATE, TextSearchSupport.KEYWORD)
        )) {
            @Override
            protected PersistentEntityCriteriaQuery<Object> createQuery(MethodMatchContext matchContext,
                                                                        PersistentEntityCriteriaBuilder cb,
                                                                        List<AnnotationValue<Join>> joinSpecs) {
                return super.createDefaultCountQuery(matchContext, cb, joinSpecs);
            }

            @Override
            protected FindersUtils.InterceptorMatch resolveReturnTypeAndInterceptor(MethodMatchContext matchContext) {
                return FindersUtils.pickCountInterceptor(matchContext, matchContext.getReturnType());
            }

            @Override
            protected DataMethod.OperationType getOperationType() {
                return DataMethod.OperationType.COUNT;
            }
        };
    }

}
