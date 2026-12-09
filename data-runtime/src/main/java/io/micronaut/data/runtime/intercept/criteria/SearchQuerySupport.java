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
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.annotation.search.HybridSearchMethod;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery;
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot;
import io.micronaut.data.model.jpa.criteria.impl.AbstractCriteriaBuilder;
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression;
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.model.search.SearchQuery;
import io.micronaut.data.model.search.SearchResult;
import io.micronaut.data.model.search.SearchResults;
import io.micronaut.data.model.search.TextMatchOptions;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.search.UnsupportedSearchFeatureException;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.vector.search.Score;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The criteria queries and the result handling of {@code search(SearchQuery)}, shared by the blocking,
 * reactive and async interceptors.
 *
 * @since 5.3.0
 */
@Internal
public final class SearchQuerySupport {

    /**
     * The largest page of a hybrid search whose highlights are computed for its hits only, by one text
     * query restricted to their identifiers; within the IN list limit of every store.
     */
    private static final int MAX_HIGHLIGHT_PAGE = 1000;

    private SearchQuerySupport() {
    }

    /**
     * The criteria builder that renders the queries of {@code search(SearchQuery)}.
     *
     * @param criteriaBuilder The criteria builder of the repository operations
     * @param operations The repository operations, named by the exception
     * @return The criteria builder
     * @throws UnsupportedOperationException When the operations use another criteria builder, such as
     * the one of a JPA provider, which cannot render a full-text search
     */
    public static AbstractCriteriaBuilder criteriaBuilder(CriteriaBuilder criteriaBuilder, Object operations) {
        if (criteriaBuilder instanceof AbstractCriteriaBuilder abstractCriteriaBuilder) {
            return abstractCriteriaBuilder;
        }
        throw new UnsupportedOperationException("search(SearchQuery) is not supported by " + operations.getClass().getSimpleName()
            + ": its criteria builder " + criteriaBuilder.getClass().getName() + " cannot render a full-text search");
    }

    /**
     * Finds the {@link SearchQuery} argument, or builds it from the search string and the vector of a
     * derived hybrid finder such as {@code hybridSearchByTitleSearchAndEmbeddingNear(String, Vector)}.
     *
     * @param context The invocation context
     * @return The query
     */
    public static SearchQuery findSearchQuery(MethodInvocationContext<?, ?> context) {
        Object[] values = context.getParameterValues();
        for (Object value : values) {
            if (value instanceof SearchQuery searchQuery) {
                return searchQuery;
            }
        }
        AnnotationValue<HybridSearchMethod> hybrid = context.getAnnotation(HybridSearchMethod.class);
        if (hybrid == null) {
            throw new IllegalArgumentException("The search query may not be null.");
        }
        return hybridSearchQuery(context, hybrid, values);
    }

    /**
     * Builds the query of a derived hybrid finder from its search string and its query vector.
     */
    private static SearchQuery hybridSearchQuery(MethodInvocationContext<?, ?> context,
                                                 AnnotationValue<HybridSearchMethod> hybrid,
                                                 Object[] values) {
        String text = null;
        Vector vector = null;
        String queryParameter = hybrid.stringValue("queryParameter").orElse(null);
        boolean byName = queryParameter != null && !queryParameter.isEmpty();
        io.micronaut.core.type.Argument<?>[] arguments = byName ? context.getArguments() : io.micronaut.core.type.Argument.ZERO_ARGUMENTS;
        for (int i = 0; i < values.length; i++) {
            Object value = values[i];
            // the search string is the parameter the matcher named, or the first String when it named none
            boolean isQuery = byName ? arguments[i].getName().equals(queryParameter) : value instanceof String;
            if (isQuery && value instanceof String string && text == null) {
                text = string;
            } else if (value instanceof Vector v && vector == null) {
                vector = v;
            }
        }
        if (text == null || vector == null) {
            throw new IllegalArgumentException("A hybrid search finder needs the search string and the query vector");
        }
        return SearchQuery.builder(text)
            .fields(hybrid.stringValues("fields"))
            .vector(hybrid.getRequiredValue("vectorProperty", String.class), vector)
            .build();
    }

    /**
     * Builds the text match with the relevance score and the highlights projected, ordered by the
     * score unless the pageable sorts.
     *
     * @param cb The criteria builder
     * @param rootEntity The entity
     * @param searchQuery The query
     * @param pageable The pageable
     * @return The criteria query
     */
    public static PersistentEntityCriteriaQuery<SearchResults> textQuery(AbstractCriteriaBuilder cb,
                                                                        Class<Object> rootEntity,
                                                                        SearchQuery searchQuery,
                                                                        Pageable pageable) {
        return textQuery(cb, rootEntity, searchQuery, pageable, true, null);
    }

    /**
     * Builds the text match with the relevance score projected, ordered by the score unless the pageable
     * sorts, optionally without the highlights or restricted to some identifiers.
     *
     * @param cb The criteria builder
     * @param rootEntity The entity
     * @param searchQuery The query
     * @param pageable The pageable
     * @param highlight Whether the highlight fields of the query are projected; they are checked either way
     * @param ids The identifiers the hits are restricted to, or {@code null} for every match
     * @return The criteria query
     * @throws IllegalArgumentException When the pageable is an unsorted cursor, which cannot follow the score order
     */
    public static PersistentEntityCriteriaQuery<SearchResults> textQuery(AbstractCriteriaBuilder cb,
                                                                        Class<Object> rootEntity,
                                                                        SearchQuery searchQuery,
                                                                        Pageable pageable,
                                                                        boolean highlight,
                                                                        @Nullable Collection<Object> ids) {
        if (pageable.getMode() != Pageable.Mode.OFFSET && !pageable.isSorted()) {
            // the cursor continues after the sort values of entity properties, so its unique sort by the identifier would replace the score order
            throw new IllegalArgumentException("A search ordered by relevance cannot be paged with an unsorted cursor: "
                + "the cursor sorts by the identifier instead of the score. Use an offset Pageable, or sort the cursored page by entity properties");
        }
        PersistentEntityCriteriaQuery<SearchResults> criteriaQuery = cb.createQuery(SearchResults.class);
        PersistentEntityRoot<Object> root = criteriaQuery.from(rootEntity);
        List<Expression<?>> fields = resolveFields(root, searchQuery);
        ParameterExpression<String> queryParameter = cb.parameter(String.class, null, searchQuery.getQuery());
        TextMatchOptions options = textMatchOptions(root, searchQuery);
        Expression<Double> score = cb.searchScore(fields, queryParameter, searchQuery.getMode(), options);
        Predicate match = cb.textMatch(fields, queryParameter, searchQuery.getMode(), options);
        if (searchQuery.getMinScore() != null && !searchQuery.isHybrid()) {
            // the store drops the hits below the threshold, so the page and the total are exact; a hybrid
            // threshold compares the fused score instead, in fuse()
            match = cb.and(match, cb.greaterThanOrEqualTo(score, cb.parameter(Double.class, null, searchQuery.getMinScore())));
        }
        if (ids != null) {
            PersistentProperty identity = Objects.requireNonNull(root.getPersistentEntity().getIdentity());
            match = cb.and(match, root.get(identity.getName()).in(ids));
        }
        criteriaQuery.where(match);
        Set<String> highlightFields = resolveHighlightFields(root, searchQuery);
        List<Selection<?>> selections = new ArrayList<>(2 + highlightFields.size());
        selections.add(root);
        selections.add(score.alias(TextSearchSupport.SCORE_ALIAS));
        for (String field : highlightFields) {
            Expression<String> highlightField = root.get(requireSearchField(root, field));
            if (highlight) {
                selections.add(cb.searchHighlight(highlightField, queryParameter, searchQuery.getMode(), highlightOptions(options, field)).alias(TextSearchSupport.highlightAlias(field)));
            }
        }
        criteriaQuery.multiselect(selections);
        if (!pageable.getSort().isSorted()) {
            criteriaQuery.orderBy(scoreOrder(cb, root, score));
        }
        return criteriaQuery;
    }

    /**
     * Builds the count query of a non-hybrid {@link SearchQuery}: the same fields, options, and minimum score
     * threshold as {@link #textQuery}, without sorting, highlights projection, or pagination.
     *
     * @param cb The criteria builder
     * @param rootEntity The entity
     * @param searchQuery The query
     * @return The criteria query counting the matching hits
     */
    public static PersistentEntityCriteriaQuery<Long> countQuery(AbstractCriteriaBuilder cb,
                                                                 Class<Object> rootEntity,
                                                                 SearchQuery searchQuery) {
        PersistentEntityCriteriaQuery<Long> criteriaQuery = cb.createQuery(Long.class);
        PersistentEntityRoot<Object> root = criteriaQuery.from(rootEntity);
        List<Expression<?>> fields = resolveFields(root, searchQuery);
        ParameterExpression<String> queryParameter = cb.parameter(String.class, null, searchQuery.getQuery());
        TextMatchOptions options = textMatchOptions(root, searchQuery);
        Predicate match = cb.textMatch(fields, queryParameter, searchQuery.getMode(), options);
        if (searchQuery.getMinScore() != null) {
            Expression<Double> score = cb.searchScore(fields, queryParameter, searchQuery.getMode(), options);
            match = cb.and(match, cb.greaterThanOrEqualTo(score, cb.parameter(Double.class, null, searchQuery.getMinScore())));
        }
        for (String field : resolveHighlightFields(root, searchQuery)) {
            requireSearchField(root, field);
        }
        criteriaQuery.select(cb.count(root));
        criteriaQuery.where(match);
        return criteriaQuery;
    }

    /**
     * @param criteriaQuery A query built by {@link #countQuery}
     * @return The same query, typed by {@link Long}
     */
    @SuppressWarnings("unchecked")
    public static CriteriaQuery<Long> countCriteriaQuery(PersistentEntityCriteriaQuery<Long> criteriaQuery) {
        return (CriteriaQuery<Long>) (CriteriaQuery<?>) criteriaQuery;
    }

    /**
     * The relevance order of a text query: the score, best first, and then the identity, so hits of equal
     * score neither repeat nor go missing across offset pages.
     */
    private static List<Order> scoreOrder(AbstractCriteriaBuilder cb, PersistentEntityRoot<Object> root, Expression<Double> score) {
        PersistentEntity persistentEntity = root.getPersistentEntity();
        if (persistentEntity.hasCompositeIdentity()) {
            return List.of(cb.desc(score));
        }
        PersistentProperty identity = persistentEntity.getIdentity();
        if (identity == null || identity instanceof Embedded) {
            return List.of(cb.desc(score));
        }
        return List.of(cb.desc(score), cb.asc(root.get(identity.getName())));
    }

    /**
     * Builds the nearest-neighbour query of the vector property, closest first.
     *
     * @param cb The criteria builder
     * @param rootEntity The entity
     * @param searchQuery The query
     * @return The criteria query
     */
    public static PersistentEntityCriteriaQuery<SearchResults> vectorQuery(AbstractCriteriaBuilder cb,
                                                                          Class<Object> rootEntity,
                                                                          SearchQuery searchQuery) {
        PersistentEntityCriteriaQuery<SearchResults> criteriaQuery = cb.createQuery(SearchResults.class);
        PersistentEntityRoot<Object> root = criteriaQuery.from(rootEntity);
        Expression<Double> score = cb.function(
            VectorScoringDialectSupport.SCORE_FUNCTION,
            Double.class,
            root.get(Objects.requireNonNull(searchQuery.getVectorProperty())),
            cb.parameter(Vector.class, null, searchQuery.getVector())
        );
        criteriaQuery.multiselect(root, score.alias(TextSearchSupport.SCORE_ALIAS));
        // rows without an embedding have no distance and must not take candidate places
        criteriaQuery.where(cb.isNotNull(root.get(searchQuery.getVectorProperty())));
        criteriaQuery.orderBy(cb.asc(score));
        return criteriaQuery;
    }

    /**
     * Builds the one query of a hybrid search a store fuses itself: the text match restricts, and the
     * {@link TextSearchSupport#HYBRID_SCORE_FUNCTION} of the text score, the vector score, the weights
     * and the candidate window is projected as the score and orders the hits. The result holds the whole
     * fused window; {@link #pageHybrid} cuts the page. The query carries neither the rank constant nor
     * highlights, so {@link #fusesNatively} only sends it for a query with the default rank constant and
     * no highlights.
     *
     * @param cb The criteria builder
     * @param rootEntity The entity
     * @param searchQuery The query
     * @param pageable The requested page, which sizes the window
     * @return The criteria query
     * @throws IllegalArgumentException When the vector property of the query is not a {@link Vector} property
     */
    public static PersistentEntityCriteriaQuery<SearchResults> hybridQuery(AbstractCriteriaBuilder cb,
                                                                          Class<Object> rootEntity,
                                                                          SearchQuery searchQuery,
                                                                          Pageable pageable) {
        int candidates = hybridWindow(searchQuery, pageable).getSize();
        PersistentEntityCriteriaQuery<SearchResults> criteriaQuery = cb.createQuery(SearchResults.class);
        PersistentEntityRoot<Object> root = criteriaQuery.from(rootEntity);
        // the in-memory fusion checks this before its vector query runs; the store would only report an index error
        requireVectorProperty(root.getPersistentEntity(), searchQuery);
        List<Expression<?>> fields = resolveFields(root, searchQuery);
        ParameterExpression<String> queryParameter = cb.parameter(String.class, null, searchQuery.getQuery());
        TextMatchOptions options = textMatchOptions(root, searchQuery);
        Expression<Double> textScore = cb.searchScore(fields, queryParameter, searchQuery.getMode(), options);
        Expression<Double> vectorScore = cb.function(
            VectorScoringDialectSupport.SCORE_FUNCTION,
            Double.class,
            root.get(Objects.requireNonNull(searchQuery.getVectorProperty())),
            cb.parameter(Vector.class, null, searchQuery.getVector())
        );
        Expression<Double> score = cb.function(
            TextSearchSupport.HYBRID_SCORE_FUNCTION,
            Double.class,
            textScore,
            vectorScore,
            // literals, not parameters: the builder reads them while it assembles the pipeline
            new LiteralExpression<>(searchQuery.getTextWeight()),
            new LiteralExpression<>(searchQuery.getVectorWeight()),
            new LiteralExpression<>(candidates)
        );
        criteriaQuery.where(cb.textMatch(fields, queryParameter, searchQuery.getMode(), options));
        criteriaQuery.multiselect(root, score.alias(TextSearchSupport.SCORE_ALIAS));
        criteriaQuery.orderBy(cb.desc(score));
        return criteriaQuery;
    }

    /**
     * Whether the operations fuse a hybrid query themselves. The natively fused query of {@link #hybridQuery}
     * carries neither a rank constant nor highlights, so a query with another rank constant than
     * {@value SearchQuery#DEFAULT_RANK_CONSTANT}, or with highlights, is always fused in memory.
     *
     * @param operations The repository operations
     * @param searchQuery The query
     * @param persistentEntity The searched entity
     * @return Whether the operations fuse this hybrid query themselves
     */
    public static boolean fusesNatively(Object operations, SearchQuery searchQuery, RuntimePersistentEntity<?> persistentEntity) {
        return operations instanceof NativeHybridSearch nativeHybridSearch
            && searchQuery.getRankConstant() == SearchQuery.DEFAULT_RANK_CONSTANT
            && !requestsHighlights(persistentEntity, searchQuery)
            && nativeHybridSearch.supportsNativeHybridSearch(searchQuery, persistentEntity);
    }

    /**
     * @param persistentEntity The searched entity
     * @param searchQuery The query
     * @return Whether the query highlights at least one field: a field it names, or a highlightable search
     * field when it highlights the declared fields
     */
    public static boolean requestsHighlights(PersistentEntity persistentEntity, SearchQuery searchQuery) {
        if (!searchQuery.getHighlightFields().isEmpty()) {
            return true;
        }
        if (searchQuery.isHighlightingDeclaredFields()) {
            for (PersistentProperty property : TextSearchSupport.searchFields(persistentEntity)) {
                if (TextSearchSupport.isHighlightable(property)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether an in-memory fused hybrid search runs its text ranking. A text weight of {@code 0} scores
     * no text hit, so the ranking only runs when it also supplies the highlights of the window.
     *
     * @param persistentEntity The searched entity
     * @param searchQuery The hybrid query
     * @param highlightPage Whether the page is highlighted by a query of its own, {@link #highlightsPageOnly}
     * @return Whether the text query runs
     */
    public static boolean runsTextRanking(PersistentEntity persistentEntity, SearchQuery searchQuery, boolean highlightPage) {
        return searchQuery.getTextWeight() != 0 || !highlightPage && requestsHighlights(persistentEntity, searchQuery);
    }

    /**
     * Whether an in-memory fused hybrid search runs its vector ranking: a vector weight of {@code 0} scores
     * no vector hit.
     *
     * @param searchQuery The hybrid query
     * @return Whether the vector query runs
     */
    public static boolean runsVectorRanking(SearchQuery searchQuery) {
        return searchQuery.getVectorWeight() != 0;
    }

    /**
     * @param operations The operations that ran a natively fused query
     * @param failure Its failure, unwrapped from a {@link java.util.concurrent.CompletionException}
     * @return Whether the store cannot fuse natively, so the query is fused in memory instead
     */
    public static boolean nativeFusionUnavailable(Object operations, Throwable failure) {
        Throwable cause = failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        return operations instanceof NativeHybridSearch nativeHybridSearch && nativeHybridSearch.nativeHybridSearchUnavailable(cause);
    }

    /**
     * Cuts the page of a natively fused ranking the way {@link #fuse} does: hits without a score or
     * below the minimum are dropped, and the total counts the fused window.
     *
     * @param results The fused hits, best first
     * @param searchQuery The query
     * @param pageable The requested page
     * @return The page
     */
    public static SearchResults<Object> pageHybrid(@Nullable SearchResults<Object> results, SearchQuery searchQuery, Pageable pageable) {
        List<FusedHit> fused = new ArrayList<>();
        for (SearchResult<Object> hit : orEmpty(results).results()) {
            FusedHit fusedHit = new FusedHit(hit.entity());
            fusedHit.score = hit.score().value();
            fusedHit.highlights = hit.rawHighlights();
            fused.add(fusedHit);
        }
        return page(fused, searchQuery, pageable);
    }

    /**
     * Validates the pageable of a hybrid search and sizes the candidate window of both rankings, which is
     * {@code candidates} whatever the page, so that every page is cut from the same fused ranking and a
     * page past its end is empty.
     *
     * @param searchQuery The query
     * @param pageable The requested page
     * @return The window each ranking fetches
     */
    public static Pageable hybridWindow(SearchQuery searchQuery, Pageable pageable) {
        if (pageable.getSort().isSorted()) {
            throw new IllegalArgumentException("A hybrid search orders by the fused score; a sort cannot be applied");
        }
        if (pageable.getMode() != Pageable.Mode.OFFSET) {
            throw new IllegalArgumentException("A hybrid search supports offset paging only");
        }
        return Pageable.from(0, searchQuery.getCandidates());
    }

    /**
     * Whether the highlights of a hybrid search are computed for the hits of the page only, by a third
     * query restricted to their identifiers, rather than for every hit of the text window: the query
     * highlights at least one field, the page holds at most {@value #MAX_HIGHLIGHT_PAGE} hits, and the entity has a single
     * identifier the hits can be restricted to.
     *
     * @param persistentEntity The entity
     * @param searchQuery The hybrid query
     * @param pageable The requested page
     * @return Whether the window is fetched without highlights and the page highlighted afterwards
     */
    public static boolean highlightsPageOnly(RuntimePersistentEntity<Object> persistentEntity, SearchQuery searchQuery, Pageable pageable) {
        if (!requestsHighlights(persistentEntity, searchQuery) || pageable.isUnpaged() || pageable.getSize() > MAX_HIGHLIGHT_PAGE
            || persistentEntity.hasCompositeIdentity()) {
            return false;
        }
        RuntimePersistentProperty<Object> identity = persistentEntity.getIdentity();
        return identity != null && !persistentEntity.hasCompositeIdentity() && !(identity instanceof Embedded);
    }

    /**
     * @param persistentEntity The entity
     * @param page A fused page
     * @return The identifiers of its hits, which the highlight query is restricted to
     */
    public static List<Object> pageIds(RuntimePersistentEntity<Object> persistentEntity, SearchResults<Object> page) {
        List<Object> ids = new ArrayList<>(page.results().size());
        for (SearchResult<Object> hit : page.results()) {
            ids.add(identity(persistentEntity, hit.entity()));
        }
        return ids;
    }

    /**
     * The fused page with the highlights of the text query restricted to its hits. A hit that only the
     * vector ranking found keeps no highlights.
     *
     * @param persistentEntity The entity
     * @param page The fused page
     * @param highlighted The highlighted text hits of the page
     * @return The page with the highlights
     */
    public static SearchResults<Object> withHighlights(RuntimePersistentEntity<Object> persistentEntity,
                                                       SearchResults<Object> page,
                                                       @Nullable SearchResults<Object> highlighted) {
        Map<Object, Map<String, List<String>>> highlights = new HashMap<>();
        for (SearchResult<Object> hit : orEmpty(highlighted)) {
            highlights.put(identity(persistentEntity, hit.entity()), hit.rawHighlights());
        }
        List<SearchResult<Object>> results = new ArrayList<>(page.results().size());
        for (SearchResult<Object> hit : page.results()) {
            results.add(SearchResult.of(hit.entity(), hit.score(), highlights.getOrDefault(identity(persistentEntity, hit.entity()), Map.of())));
        }
        return SearchResults.of(results, page.totalHits());
    }

    /**
     * Renders the nearest-neighbour query and then checks its vector property, so a store without vector
     * search reports that first and a property that holds no vector never reaches the database. The text
     * query of the same entity has already rendered, so an {@link UnsupportedOperationException} or
     * {@link IllegalStateException} while rendering comes from the vector score the store cannot render,
     * and is reported as an unsupported hybrid search with the failure as its cause. The query runs
     * afterwards, outside this method, so a failure while it runs or its rows are read is not relabelled.
     *
     * @param criteriaOperations The prepared query criteria operations
     * @param criteriaQuery The query built by {@link #vectorQuery}, with its window applied
     * @param persistentEntity The entity
     * @param searchQuery The query
     * @param operations The operations, named by the unsupported search exception
     * @return The prepared query to run
     * @throws io.micronaut.data.model.search.UnsupportedSearchFeatureException When the store cannot render the vector score
     * @throws IllegalArgumentException When the vector property is not a {@link Vector}
     */
    public static PreparedQuery<Object, SearchResults<Object>> renderVectorQuery(AbstractPreparedQueryCriteriaRepositoryOperations criteriaOperations,
                                                                                PersistentEntityCriteriaQuery<SearchResults> criteriaQuery,
                                                                                PersistentEntity persistentEntity,
                                                                                SearchQuery searchQuery,
                                                                                Object operations) {
        PreparedQuery<Object, SearchResults<Object>> preparedQuery;
        try {
            preparedQuery = criteriaOperations.createFindOne(resultsQuery(criteriaQuery));
        } catch (UnsupportedOperationException | IllegalStateException e) {
            UnsupportedSearchFeatureException unsupported = new UnsupportedSearchFeatureException(SearchCapability.HYBRID, operations.getClass().getSimpleName());
            unsupported.initCause(e);
            throw unsupported;
        }
        requireVectorProperty(persistentEntity, searchQuery);
        return preparedQuery;
    }

    /**
     * Renders a query of {@link #textQuery}, so that a hybrid search renders both its queries before either runs.
     *
     * @param criteriaOperations The prepared query criteria operations
     * @param criteriaQuery The query, with its pageable applied
     * @return The prepared query to run
     */
    public static PreparedQuery<Object, SearchResults<Object>> renderQuery(AbstractPreparedQueryCriteriaRepositoryOperations criteriaOperations,
                                                                          PersistentEntityCriteriaQuery<SearchResults> criteriaQuery) {
        return criteriaOperations.createFindOne(resultsQuery(criteriaQuery));
    }

    /**
     * Checks that the vector property named by a hybrid query holds a {@link Vector}.
     *
     * @param persistentEntity The entity
     * @param searchQuery The hybrid query
     * @throws IllegalArgumentException When the property is missing or not a {@link Vector}
     */
    public static void requireVectorProperty(PersistentEntity persistentEntity, SearchQuery searchQuery) {
        String property = Objects.requireNonNull(searchQuery.getVectorProperty());
        PersistentProperty persistentProperty = persistentEntity.getPropertyByName(property);
        if (persistentProperty == null || !persistentProperty.isAssignable(Vector.class)) {
            throw new IllegalArgumentException("Property '" + property + "' of entity " + persistentEntity.getSimpleName()
                + " is not a Vector property; a hybrid search ranks by the similarity of a vector property");
        }
    }

    /**
     * @param criteriaQuery A query built by {@link #textQuery} or {@link #vectorQuery}
     * @return The same query, typed by its results
     */
    @SuppressWarnings("unchecked")
    public static CriteriaQuery<SearchResults<Object>> resultsQuery(PersistentEntityCriteriaQuery<SearchResults> criteriaQuery) {
        return (CriteriaQuery<SearchResults<Object>>) (CriteriaQuery<?>) criteriaQuery;
    }

    /**
     * Merges the text hits and the vector hits with reciprocal rank fusion: each hit scores
     * {@code weight / (k + rank)} per ranking it appears in, and the sums order the result. The page
     * is cut from the fused list, which both rankings fill with {@code candidates} hits whatever the page. The total hits are the size of the fused list, the distinct hits of
     * both candidate windows left after {@code minScore}, not the number of rows matching the text or
     * having a vector.
     *
     * @param persistentEntity The entity, for the identity of a hit
     * @param textResults The text hits, best first
     * @param vectorResults The vector hits, closest first
     * @param searchQuery The query
     * @param pageable The requested page
     * @return The fused page
     */
    public static SearchResults<Object> fuse(RuntimePersistentEntity<Object> persistentEntity,
                                             @Nullable SearchResults<Object> textResults,
                                             @Nullable SearchResults<Object> vectorResults,
                                             SearchQuery searchQuery,
                                             Pageable pageable) {
        Map<Object, FusedHit> hits = new LinkedHashMap<>();
        // a double denominator, so a large rank constant cannot overflow and drop hits
        double k = searchQuery.getRankConstant();
        int rank = 1;
        for (SearchResult<Object> hit : orEmpty(textResults)) {
            FusedHit fused = hits.computeIfAbsent(identity(persistentEntity, hit.entity()), key -> new FusedHit(hit.entity()));
            fused.score += searchQuery.getTextWeight() / (k + rank);
            fused.highlights = hit.rawHighlights();
            rank++;
        }
        rank = 1;
        for (SearchResult<Object> hit : orEmpty(vectorResults)) {
            FusedHit fused = hits.computeIfAbsent(identity(persistentEntity, hit.entity()), key -> new FusedHit(hit.entity()));
            fused.score += searchQuery.getVectorWeight() / (k + rank);
            rank++;
        }
        return page(new ArrayList<>(hits.values()), searchQuery, pageable);
    }

    private static SearchResults<Object> page(List<FusedHit> hits, SearchQuery searchQuery, Pageable pageable) {
        Double minScore = searchQuery.getMinScore();
        List<FusedHit> fused = new ArrayList<>(hits.size());
        for (FusedHit hit : hits) {
            if (hit.score > 0 && (minScore == null || hit.score >= minScore)) {
                fused.add(hit);
            }
        }
        fused.sort(Comparator.comparingDouble((FusedHit hit) -> hit.score).reversed());

        int from = 0;
        int to = fused.size();
        if (!pageable.isUnpaged()) {
            from = (int) Math.min(pageable.getOffset(), fused.size());
            to = (int) Math.min((long) from + pageable.getSize(), fused.size());
        }
        List<SearchResult<Object>> page = new ArrayList<>(to - from);
        for (FusedHit hit : fused.subList(from, to)) {
            page.add(SearchResult.of(hit.entity, new Score(hit.score), hit.highlights));
        }
        return SearchResults.of(page, fused.size());
    }

    /**
     * @param results Possibly absent results
     * @return The results, or empty results
     */
    public static SearchResults<Object> orEmpty(@Nullable SearchResults<Object> results) {
        return results == null ? SearchResults.empty() : results;
    }

    /**
     * The key merging the ranks of one row: its identifier, the values of its identifiers when it has
     * several, or the entity itself without an identifier.
     */
    private static Object identity(RuntimePersistentEntity<Object> persistentEntity, Object entity) {
        if (persistentEntity.hasCompositeIdentity()) {
            RuntimePersistentProperty<Object>[] compositeIdentity = persistentEntity.getCompositeIdentity();
            List<Object> values = new ArrayList<>(compositeIdentity.length);
            for (RuntimePersistentProperty<Object> property : compositeIdentity) {
                values.add(property.getProperty().get(entity));
            }
            return values.contains(null) ? entity : values;
        }
        RuntimePersistentProperty<Object> identity = persistentEntity.getIdentity();
        if (identity != null) {
            Object id = identity.getProperty().get(entity);
            if (id != null) {
                return id;
            }
        }
        return entity;
    }

    private static Set<String> searchFieldNames(PersistentEntityRoot<Object> root) {
        Set<String> names = new LinkedHashSet<>();
        for (PersistentProperty property : TextSearchSupport.searchFields(root.getPersistentEntity())) {
            names.add(property.getName());
        }
        return names;
    }

    /** A field named by a SearchQuery, which must be one of the entity's search fields. */
    private static String requireSearchField(PersistentEntityRoot<Object> root, String field) {
        Set<String> searchFields = searchFieldNames(root);
        if (!searchFields.contains(field)) {
            throw new IllegalArgumentException("Property '" + field + "' of entity " + root.getPersistentEntity().getSimpleName()
                + " is not a @SearchField; the search fields are " + searchFields);
        }
        return field;
    }

    /**
     * The boosts and the edit distance of a SearchQuery; each boost must name one of the searched fields,
     * as a boost of a property that is not searched would otherwise be ignored silently.
     */
    private static TextMatchOptions textMatchOptions(PersistentEntityRoot<Object> root, SearchQuery searchQuery) {
        Set<String> searched = searchQuery.getFields().isEmpty()
            ? searchFieldNames(root)
            : searchQuery.getFields();
        for (String boosted : searchQuery.getBoosts().keySet()) {
            requireSearchField(root, boosted);
            if (!searched.contains(boosted)) {
                throw new IllegalArgumentException("Property '" + boosted + "' of entity " + root.getPersistentEntity().getSimpleName()
                    + " is boosted but not searched; the searched fields are " + searched);
            }
        }
        return TextMatchOptions.of(searchQuery);
    }

    private static List<Expression<?>> resolveFields(PersistentEntityRoot<Object> root, SearchQuery searchQuery) {
        List<Expression<?>> fields = new ArrayList<>();
        if (searchQuery.getFields().isEmpty()) {
            for (PersistentProperty property : TextSearchSupport.searchFields(root.getPersistentEntity())) {
                fields.add(root.get(property.getName()));
            }
            if (fields.isEmpty()) {
                throw new IllegalStateException("Entity " + root.getPersistentEntity().getName() + " has no @SearchField properties to search");
            }
        } else {
            for (String field : searchQuery.getFields()) {
                fields.add(root.get(requireSearchField(root, field)));
            }
        }
        return fields;
    }

    /**
     * The options of one highlighted field: the edit distance and the language of the match, and the
     * boost of that field only, as a highlight rejects a boost of another field.
     */
    private static TextMatchOptions highlightOptions(TextMatchOptions options, String field) {
        if (options.boosts().isEmpty() || options.boosts().keySet().equals(Set.of(field))) {
            return options;
        }
        TextMatchOptions.Builder highlight = TextMatchOptions.builder().fuzziness(options.fuzziness()).language(options.language());
        Double boost = options.boosts().get(field);
        if (boost != null) {
            highlight.boost(field, boost);
        }
        return highlight.build();
    }

    private static Set<String> resolveHighlightFields(PersistentEntityRoot<Object> root, SearchQuery searchQuery) {
        Set<String> fields = new LinkedHashSet<>(searchQuery.getHighlightFields());
        if (searchQuery.isHighlightingDeclaredFields()) {
            for (PersistentProperty property : TextSearchSupport.searchFields(root.getPersistentEntity())) {
                if (TextSearchSupport.isHighlightable(property)) {
                    fields.add(property.getName());
                }
            }
        }
        return fields;
    }

    /**
     * Checks whether the repository method performs a {@link DataMethod.OperationType#COUNT} operation,
     * such as {@code SearchRepository#countHits(SearchQuery)}.
     *
     * @param context The method invocation context
     * @return {@code true} when the method's {@link DataMethod} operation type is {@code COUNT}
     */
    public static boolean isCountOperation(MethodInvocationContext<?, ?> context) {
        return context.enumValue(DataMethod.class, DataMethod.META_MEMBER_OPERATION_TYPE, DataMethod.OperationType.class)
            .map(type -> type == DataMethod.OperationType.COUNT)
            .orElse(false);
    }

    /**
     * A hit of one or both rankings while the fused score accumulates.
     */
    private static final class FusedHit {
        private final Object entity;
        private double score;
        private Map<String, List<String>> highlights = Map.of();

        private FusedHit(Object entity) {
            this.entity = entity;
        }
    }
}
