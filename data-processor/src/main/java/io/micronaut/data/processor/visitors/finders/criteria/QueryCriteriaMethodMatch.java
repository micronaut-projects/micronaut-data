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
package io.micronaut.data.processor.visitors.finders.criteria;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.naming.NameUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.By;
import io.micronaut.data.annotation.First;
import io.micronaut.data.annotation.Join;
import io.micronaut.data.annotation.OrderBy;
import io.micronaut.data.annotation.Projection;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.TypeRole;
import io.micronaut.data.intercept.annotation.DataMethod;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.PersistentPropertyPath;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder;
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery;
import io.micronaut.data.model.jpa.criteria.PersistentEntityFrom;
import io.micronaut.data.model.jpa.criteria.PersistentEntityQuery;
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot;
import io.micronaut.data.model.jpa.criteria.PersistentEntitySubquery;
import io.micronaut.data.model.jpa.criteria.impl.AbstractPersistentEntityCriteriaQuery;
import io.micronaut.data.model.jpa.criteria.impl.AbstractPersistentEntityQuery;
import io.micronaut.data.model.query.JoinPath;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.query.builder.sql.AbstractSqlLikeQueryBuilder;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.NestedJsonQueryBuilder;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport;
import io.micronaut.data.model.search.MatchMode;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.data.model.vector.search.Score;
import io.micronaut.data.model.vector.search.SearchResults;
import io.micronaut.data.processor.model.SourcePersistentEntity;
import io.micronaut.data.processor.model.SourcePersistentProperty;
import io.micronaut.data.processor.model.criteria.SourcePersistentEntityCriteriaBuilder;
import io.micronaut.data.processor.model.criteria.SourcePersistentEntityCriteriaQuery;
import io.micronaut.data.processor.model.criteria.impl.MethodMatchSourcePersistentEntityCriteriaBuilderImpl;
import io.micronaut.data.processor.visitors.MatchFailedException;
import io.micronaut.data.processor.visitors.MethodMatchContext;
import io.micronaut.data.processor.visitors.finders.AbstractCriteriaMethodMatch;
import io.micronaut.data.processor.visitors.finders.FindersUtils;
import io.micronaut.data.processor.visitors.finders.MethodMatchInfo;
import io.micronaut.data.processor.visitors.finders.OrderByUtils;
import io.micronaut.data.processor.visitors.finders.MethodNameParser;
import io.micronaut.data.processor.visitors.finders.MethodResult;
import io.micronaut.data.processor.visitors.finders.QueryMatchId;
import io.micronaut.data.processor.visitors.finders.Restrictions;
import io.micronaut.data.processor.visitors.finders.TypeUtils;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.Element;
import io.micronaut.inject.ast.MethodElement;
import io.micronaut.inject.ast.ParameterElement;
import io.micronaut.inject.processing.ProcessingException;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Query criteria method match.
 *
 * @author Denis Stepanov
 * @since 3.2
 */
@Experimental
public class QueryCriteriaMethodMatch extends AbstractCriteriaMethodMatch {

    private static final String NEGATION = "Not";
    // The operators are only matched between two words to avoid splitting property names like "origin" or "android"
    private static final Pattern LOGICAL_OPERATOR_PATTERN = Pattern.compile("(?<=\\w)(?:And|Or)(?=\\p{Upper})");
    private static final Pattern AND_OPERATOR_PATTERN = Pattern.compile("(?<=\\w)And(?=\\p{Upper})");

    /**
     * Default constructor.
     *
     * @param matches The matches
     */
    public QueryCriteriaMethodMatch(List<MethodNameParser.Match> matches) {
        super(matches);
    }

    /**
     * Create a query from the method.
     *
     * @param matchContext The match context
     * @param cb           The criteria builder
     * @param joinSpecs    The joinSpecs
     * @return A new query
     */
    protected PersistentEntityCriteriaQuery<Object> createQuery(MethodMatchContext matchContext,
                                                                PersistentEntityCriteriaBuilder cb,
                                                                List<AnnotationValue<Join>> joinSpecs) {
        Element paginationParameter = matchContext.findParameterInRole(TypeRole.PAGEABLE);
        boolean isPageable = matchContext.hasParameterInRole(TypeRole.PAGEABLE);
        // Only pageable queries can need a pagination subquery. Pure to-one joins can use the
        // regular query, while row-multiplying joins and criteria paths require join analysis.
        boolean shouldAnalyzeJoins = isPageable && needsJoinAnalysis(matchContext, joinSpecs);
        if (!shouldAnalyzeJoins) {
            PersistentEntityCriteriaQuery<Object> criteriaQuery = createDefaultQuery(matchContext, cb, joinSpecs);
            applyParameterRole(criteriaQuery, matchContext, paginationParameter, isPageable);
            return criteriaQuery;
        }

        // Predicates, projections, and ordering can introduce joins in addition to explicit @Join specifications.
        // The analyzed query is reused as the final query when no pagination subquery is required.
        PersistentEntityCriteriaQuery<Object> criteriaQuery = createQueryWithJoinAnalysis(matchContext, cb, joinSpecs);
        // Resolve the joins the analyzed query actually produces. The join tree of the root also
        // contains association paths that were only navigated (accessing the foreign key does not
        // require a join), and those must not be turned into real joins.
        Collection<JoinPath> analyzedJoinPaths = ((AbstractPersistentEntityQuery<?, ?>) criteriaQuery)
            .toSelectQueryDefinition().getJoinPaths();
        if (isPageableWithJoins(matchContext, analyzedJoinPaths)) {
            rejectTextSearchResultsWithJoinPagination(matchContext);
            int pageableParameterIndex = List.of(matchContext.getParameters()).indexOf(paginationParameter);
            return createQueryWithJoinsAndPagination(matchContext, cb, joinSpecs, analyzedJoinPaths, pageableParameterIndex);
        }

        if (!hasPotentialPredicate(matchContext)) {
            // When join analysis did not already apply predicates, add tenant restrictions here on
            // the final query. Tenant restrictions themselves do not introduce additional joins.
            PersistentEntityRoot<Object> root = (PersistentEntityRoot<Object>) criteriaQuery.getRoots().iterator().next();
            applyPredicate(matchContext, cb, root, criteriaQuery);
        }
        applyDistinct(criteriaQuery);
        applyForUpdate(criteriaQuery);
        applyLimit(criteriaQuery, matchContext.getMethodElement());
        applyParameterRole(criteriaQuery, matchContext, paginationParameter, isPageable);
        return criteriaQuery;
    }

    private boolean needsJoinAnalysis(MethodMatchContext matchContext,
                                      List<AnnotationValue<Join>> joinSpecs) {
        return hasPotentialPredicate(matchContext)
            || hasPotentialProjectionOrOrder(matchContext)
            || hasRowMultiplyingJoinSpecs(matchContext.getRootEntity(), joinSpecs);
    }

    private boolean hasPotentialPredicate(MethodMatchContext matchContext) {
        return findMatchPart(matches, QueryMatchId.PREDICATE).isPresent()
            || !matchContext.getParametersNotInRole().isEmpty();
    }

    /**
     * Checks explicit join metadata before creating a pagination subquery. This avoids join
     * analysis for pageable queries containing only to-one joins.
     */
    private boolean hasRowMultiplyingJoinSpecs(SourcePersistentEntity persistentEntity,
                                               List<AnnotationValue<Join>> joinSpecs) {
        for (AnnotationValue<Join> joinSpec : joinSpecs) {
            String path = joinSpec.stringValue().orElse(null);
            if (path != null) {
                // Invalid paths are left for applyJoinSpecs to report while building the regular query.
                PersistentPropertyPath propertyPath = persistentEntity.getPropertyPath(path);
                if (propertyPath != null
                    && ((propertyPath.getProperty() instanceof Association association
                    && isRowMultiplyingJoin(association))
                    || propertyPath.getAssociations().stream().anyMatch(this::isRowMultiplyingJoin))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasPotentialProjectionOrOrder(MethodMatchContext matchContext) {
        if (findMatchPart(matches, QueryMatchId.PROJECTION).isPresent()
            || !matchContext.getMethodElement().getAnnotationValuesByType(Projection.class).isEmpty()
            || findMatchPart(matches, QueryMatchId.ORDER).isPresent()) {
            return true;
        }
        return !matchContext.getMethodElement()
            .getAnnotationValuesByStereotype(OrderBy.class.getName())
            .isEmpty();
    }

    private PersistentEntityCriteriaQuery<Object> createDefaultQuery(MethodMatchContext matchContext,
                                                                       PersistentEntityCriteriaBuilder cb,
                                                                       List<AnnotationValue<Join>> joinSpecs) {
        PersistentEntityCriteriaQuery<Object> query = cb.createQuery();
        PersistentEntityRoot<Object> root = query.from(matchContext.getRootEntity());
        applyJoinSpecs(root, joinSpecs);
        applyDistinct(query);
        applyProjection(matchContext, cb, root, query);
        applyPredicate(matchContext, cb, root, query);
        applyVectorScoreOrderIfNeeded(matchContext, cb, root, query);
        applyOrder(cb, root, query);
        applyOrderByAnnotation(cb, root, query, matchContext.getMethodElement());
        applyForUpdate(query);
        applyLimit(query, matchContext.getMethodElement());
        return query;
    }

    private void applyParameterRole(PersistentEntityCriteriaQuery<Object> criteriaQuery,
                                    MethodMatchContext matchContext,
                                    @Nullable Element paginationParameter,
                                    boolean isPageable) {
        if (isPageable) {
            AbstractPersistentEntityQuery<?, ?> abstractPersistentEntityQuery = (AbstractPersistentEntityQuery<?, ?>) criteriaQuery;
            abstractPersistentEntityQuery.getParametersInRole().put(List.of(matchContext.getParameters()).indexOf(paginationParameter), TypeRole.PAGEABLE);
        } else if (matchContext.hasParameterInRole(TypeRole.SORT)) {
            Element sortParameter = matchContext.findParameterInRole(TypeRole.SORT);
            AbstractPersistentEntityQuery<?, ?> abstractPersistentEntityQuery = (AbstractPersistentEntityQuery<?, ?>) criteriaQuery;
            abstractPersistentEntityQuery.getParametersInRole().put(List.of(matchContext.getParameters()).indexOf(sortParameter), TypeRole.SORT);
        } else if (matchContext.hasParameterInRole(TypeRole.LIMIT)) {
            Element limitParameter = matchContext.findParameterInRole(TypeRole.LIMIT);
            AbstractPersistentEntityQuery<?, ?> abstractPersistentEntityQuery = (AbstractPersistentEntityQuery<?, ?>) criteriaQuery;
            abstractPersistentEntityQuery.getParametersInRole().put(List.of(matchContext.getParameters()).indexOf(limitParameter), TypeRole.LIMIT);
        }
    }

    private boolean isPageableWithJoins(MethodMatchContext matchContext,
                                        Collection<JoinPath> analyzedJoinPaths) {
        Collection<JoinPath> effectiveJoinPaths = analyzedJoinPaths;
        if (isJsonQueryResult(matchContext)
                && matchContext.getQueryBuilder() instanceof SqlQueryBuilder queryBuilder
                && NestedJsonQueryBuilder.isNestedJsonSupported(queryBuilder.getDialect())) {
            effectiveJoinPaths = analyzedJoinPaths.stream()
                .filter(jp -> !jp.getJoinType().isFetch())
                .toList();
        }
        SourcePersistentEntity persistentEntity = matchContext.getRootEntity();
        return requiresPaginationSubquery(effectiveJoinPaths)
            && matchContext.getQueryBuilder() instanceof AbstractSqlLikeQueryBuilder sqlQueryBuilder
            // MySQL doesn't support subquery with limits
            && (!(sqlQueryBuilder instanceof SqlQueryBuilder queryBuilder) || queryBuilder.getDialect() != Dialect.MYSQL)
            && !persistentEntity.hasCompositeIdentity()
            && !(persistentEntity.getIdentity() instanceof Embedded);
    }

    private static boolean isJsonQueryResult(MethodMatchContext matchContext) {
        AnnotationValue<io.micronaut.data.annotation.QueryResult> queryResultAnn = matchContext.getMethodElement()
            .getAnnotation(io.micronaut.data.annotation.QueryResult.class);
        return queryResultAnn != null && queryResultAnn.enumValue("type", io.micronaut.data.annotation.QueryResult.Type.class)
            .orElse(io.micronaut.data.annotation.QueryResult.Type.TABULAR) == io.micronaut.data.annotation.QueryResult.Type.JSON;
    }

    /**
     * Creates a query that materializes joins introduced by the method criteria. The query is used
     * to inspect the resulting join tree before deciding whether pagination needs a subquery, and
     * is reused as the final query when no subquery is needed.
     */
    private PersistentEntityCriteriaQuery<Object> createQueryWithJoinAnalysis(MethodMatchContext matchContext,
                                                                               PersistentEntityCriteriaBuilder cb,
                                                                               List<AnnotationValue<Join>> joinSpecs) {

        PersistentEntityCriteriaQuery<Object> query = cb.createQuery();
        PersistentEntityRoot<Object> root = query.from(matchContext.getRootEntity());
        applyJoinSpecs(root, joinSpecs);
        // Apply predicates during analysis when they can introduce implicit joins. Because
        // applyPredicate(...) is also responsible for tenant restrictions, those restrictions
        // may be applied at this stage as well, not only when the final or filtered pagination
        // query is built.
        if (hasPotentialPredicate(matchContext)) {
            applyPredicate(matchContext, cb, root, query);
        }
        if (hasPotentialProjectionOrOrder(matchContext)) {
            // Avoid resolving projection and order paths for predicate-only methods.
            applyProjection(matchContext, cb, root, query);
            applyVectorScoreOrderIfNeeded(matchContext, cb, root, query);
            applyOrder(cb, root, query);
            applyOrderByAnnotation(cb, root, query, matchContext.getMethodElement());
        }

        return query;
    }

    /**
     * A {@code SearchResults} text search cannot be paged through the join pagination subquery: the page
     * would be cut in a subquery without the relevance order, two blocks away from the text match, and
     * Oracle rejects a {@code SCORE} outside the block of its {@code CONTAINS} (ORA-29908).
     */
    private void rejectTextSearchResultsWithJoinPagination(MethodMatchContext matchContext) {
        if (!isSearchResults(unwrapReactiveReturnType(matchContext.getReturnType()))) {
            return;
        }
        List<MethodNameParser.Match> predicateMatches = matches.stream().filter(m -> m.id() == QueryMatchId.PREDICATE).toList();
        if (predicateMatches.isEmpty() || resolveVectorPredicate(predicateMatches) != null
            || resolveTextPredicate(matchContext.getRootEntity(), predicateMatches) == null) {
            return;
        }
        throw new MatchFailedException("A SearchResults text search cannot fetch join a to-many association and take a Pageable: "
            + "the page would be cut in a subquery without the relevance order. Remove the join, or load the association separately");
    }

    /**
     * Create a special query that supports using JOINs and pagination.
     *
     * @param matchContext The match context
     * @param cb           The criteria builder
     * @param joinSpecs    The joinSpecs
     * @param analyzedJoinPaths The joins produced by the join analysis query
     * @param pageableParameterIndex The pageable parameter index
     * @return A new query
     */
    private PersistentEntityCriteriaQuery<Object> createQueryWithJoinsAndPagination(MethodMatchContext matchContext,
                                                                                    PersistentEntityCriteriaBuilder cb,
                                                                                    List<AnnotationValue<Join>> joinSpecs,
                                                                                    Collection<JoinPath> analyzedJoinPaths,
                                                                                    int pageableParameterIndex) {
        // SQL tabular results with JOINs cannot be property limited by LIMIT and OFFSET
        // Create a query that can be paginated with JOINs using a subquery
        //
        // SELECT mainEntity.* FROM MyEntity mainEntity JOIN ... WHERE mainEntity.id in (
        //     SELECT paginationEntity.id FROM MyEntity paginationEntity WHERE paginationEntity.id in (
        //        SELECT filteredEntity.id FROM MyEntity filteredEntity JOIN ... WHERE ... ;
        //     ) ORDER BY ... LIMIT ... OFFSET ...
        // ) ORDER BY ...
        //
        // NOTE: Joins might eliminate the entities so we need to include them (We might avoid them for LEFT JOINs)

        PersistentEntityCriteriaQuery<Object> mainQuery = cb.createQuery();
        PersistentEntityRoot<Object> mainRoot = mainQuery.from(matchContext.getRootEntity());

        PersistentEntitySubquery<Object> paginationSubquery = mainQuery.subquery(mainRoot.getExpressionType());
        PersistentEntityRoot<Object> paginationRoot = paginationSubquery.from(matchContext.getRootEntity());
        paginationSubquery.select(paginationRoot.id());

        // Apply pagination and sort to do subquery
        // NOTE: Sort shouldn't be applied if unpaged
        AbstractPersistentEntityQuery<?, ?> abstractPersistentEntityQuery = (AbstractPersistentEntityQuery<?, ?>) paginationSubquery;
        abstractPersistentEntityQuery.getParametersInRole().put(pageableParameterIndex, TypeRole.PAGEABLE_REQUIRED);

        PersistentEntitySubquery<Object> filteredSubquery = paginationSubquery.subquery(mainRoot.getExpressionType());
        PersistentEntityRoot<Object> filteredRoot = filteredSubquery.from(matchContext.getRootEntity());
        filteredSubquery.select(filteredRoot.id());

        paginationSubquery.where(paginationRoot.id().in(filteredSubquery));
        mainQuery.where(mainRoot.id().in(paginationSubquery));

        applyProjection(matchContext, cb, mainRoot, mainQuery);
        applyPredicate(matchContext, cb, filteredRoot, filteredSubquery);
//        applyOrder(cb, filteredRoot, filteredSubquery);
//        applyOrderByAnnotation(cb, filteredRoot, filteredSubquery, matchContext.getMethodElement());
        applyOrder(cb, mainRoot, mainQuery);
        applyOrderByAnnotation(cb, mainRoot, mainQuery, matchContext.getMethodElement());

        applyForUpdate(mainQuery);

        applyLimit(filteredSubquery, matchContext.getMethodElement());

        applyDistinct(mainQuery);

        // Copy non-row-multiplying joins into the pagination subquery so pageable sort paths
        // resolve against aliases in that scope. Row-multiplying joins remain on the filtered query.
        applyPaginationJoins(analyzedJoinPaths, paginationRoot);
        applyJoinSpecs(filteredRoot, joinSpecs);
        if (isJsonQueryResult(matchContext)
                && matchContext.getQueryBuilder() instanceof SqlQueryBuilder queryBuilder
                && NestedJsonQueryBuilder.isNestedJsonSupported(queryBuilder.getDialect())) {
            applyJsonMainJoins(analyzedJoinPaths, mainRoot);
        } else {
            applyJoinSpecs(mainRoot, joinSpecs);
        }

        // Sort last query
        AbstractPersistentEntityQuery<?, ?> mainEntityQuery = (AbstractPersistentEntityQuery<?, ?>) mainQuery;
        mainEntityQuery.getParametersInRole().put(pageableParameterIndex, TypeRole.SORT);

        return mainQuery;
    }

    private void applyJsonMainJoins(Collection<JoinPath> analyzedJoinPaths,
                                      PersistentEntityFrom<?, ?> mainRoot) {
        // Keep fetch paths so NestedJsonQueryBuilder builds the nested JSON graph, plus
        // non-row-multiplying joins that sorting on mainQuery might reference. Row-multiplying
        // non-fetch joins already filtered paginationSubquery via filteredSubquery.
        List<JoinPath> orderedJoinPaths = analyzedJoinPaths.stream()
            .sorted(Comparator.comparingInt(joinPath -> joinPath.getAssociationPath().length))
            .toList();
        for (JoinPath analyzedJoinPath : orderedJoinPaths) {
            if (!analyzedJoinPath.getJoinType().isFetch() && isRowMultiplyingJoin(analyzedJoinPath)) {
                continue;
            }
            String alias = analyzedJoinPath.getAlias().orElse(null);
            if (alias == null) {
                mainRoot.join(analyzedJoinPath.getPath(), analyzedJoinPath.getJoinType());
            } else {
                mainRoot.join(analyzedJoinPath.getPath(), analyzedJoinPath.getJoinType(), alias);
            }
        }
    }

    private void applyPaginationJoins(Collection<JoinPath> analyzedJoinPaths,
                                      PersistentEntityFrom<?, ?> paginationFrom) {
        // Shortest paths first so that an intermediate join is created with its own type and not
        // with the type of a nested join that happens to be visited before it.
        List<JoinPath> orderedJoinPaths = analyzedJoinPaths.stream()
            .sorted(Comparator.comparingInt(joinPath -> joinPath.getAssociationPath().length))
            .toList();
        for (JoinPath analyzedJoinPath : orderedJoinPaths) {
            if (isRowMultiplyingJoin(analyzedJoinPath)) {
                continue;
            }
            Join.Type joinType = toPaginationJoinType(analyzedJoinPath.getJoinType());
            String alias = analyzedJoinPath.getAlias().orElse(null);
            if (alias == null) {
                paginationFrom.join(analyzedJoinPath.getPath(), joinType);
            } else {
                paginationFrom.join(analyzedJoinPath.getPath(), joinType, alias);
            }
        }
    }

    private Join.Type toPaginationJoinType(Join.@Nullable Type joinType) {
        // The pagination subquery selects only root IDs, so fetch semantics are unnecessary there.
        if (joinType == null) {
            return Join.Type.DEFAULT;
        }
        return switch (joinType) {
            case LEFT_FETCH -> Join.Type.LEFT;
            case RIGHT_FETCH -> Join.Type.RIGHT;
            case INNER_FETCH -> Join.Type.INNER;
            case FETCH -> Join.Type.DEFAULT;
            case OUTER_FETCH -> Join.Type.OUTER;
            default -> joinType;
        };
    }

    private boolean requiresPaginationSubquery(Collection<JoinPath> joinPaths) {
        return joinPaths.stream().anyMatch(this::isRowMultiplyingJoin);
    }

    private boolean isRowMultiplyingJoin(JoinPath joinPath) {
        for (Association association : joinPath.getAssociationPath()) {
            if (isRowMultiplyingJoin(association)) {
                return true;
            }
        }
        return false;
    }

    private boolean requiresPaginationSubquery(PersistentEntityFrom<?, ?> from) {
        for (var join : from.getPersistentJoins()) {
            if (isRowMultiplyingJoin(join.getAssociation()) || requiresPaginationSubquery(join)) {
                return true;
            }
        }
        return false;
    }

    private boolean isRowMultiplyingJoin(Association association) {
        Relation.Kind kind = association.getKind();
        return kind == Relation.Kind.ONE_TO_MANY || kind == Relation.Kind.MANY_TO_MANY;
    }

    /**
     * Create a count query.
     *
     * @param matchContext The match context
     * @param cb           The criteria builder
     * @param joinSpecs    The joinSpecs
     * @return A new query
     */
    protected final PersistentEntityCriteriaQuery<Object> createDefaultCountQuery(MethodMatchContext matchContext,
                                                                                  PersistentEntityCriteriaBuilder cb,
                                                                                  List<AnnotationValue<Join>> joinSpecs) {

        PersistentEntityCriteriaQuery<Object> query = cb.createQuery();
        PersistentEntityRoot<Object> root = query.from(matchContext.getRootEntity());
        applyPredicate(matchContext, cb, root, query);

        String projectionPart = findMatchPart(matches, QueryMatchId.PROJECTION).orElse(null);
        Expression<?> countExpression = root;
        if (StringUtils.isNotEmpty(projectionPart)) {
            countExpression = getProperty(root, Objects.requireNonNull(projectionPart));
        }

        applyJoinSpecs(root, joinSpecs);

        boolean distinct = !joinSpecs.isEmpty()
            || requiresPaginationSubquery(root)
            || findMatchPart(matches, QueryMatchId.DISTINCT).isPresent();
        query.select(distinct ? cb.countDistinct(countExpression) : cb.count(countExpression));

        return query;
    }

    private void applyForUpdate(PersistentEntityCriteriaQuery<Object> query) {
        findMatchPart(matches, QueryMatchId.FOR_UPDATE)
            .ifPresent(text -> query.forUpdate(true));
    }

    private void applyOrder(PersistentEntityCriteriaBuilder cb,
                            PersistentEntityRoot<Object> root,
                            PersistentEntityQuery<Object> query) {
        findMatchPart(matches, QueryMatchId.ORDER).ifPresent(text -> applyOrderBy(text, root, query, cb));
    }

    private void applyOrderByAnnotation(PersistentEntityCriteriaBuilder cb,
                                                PersistentEntityRoot<Object> root,
                                                PersistentEntityQuery<Object> query,
                                                AnnotationMetadata annotationMetadata) {
        List<Order> orders = new ArrayList<>();
        for (AnnotationValue<?> av : annotationMetadata.getAnnotationValuesByStereotype(OrderBy.class.getName())) {
            orders.add(cb.sort(
                findOrderProperty(root, av.stringValue().orElseThrow()),
                !av.booleanValue("descending").orElse(false),
                av.booleanValue("ignoreCase").orElse(false),
                OrderByUtils.getNullPrecedence(av)
            ));
        }
        if (!orders.isEmpty()) {
            query.orderBy(orders);
        }
    }

    private <T> Expression<?> findOrderProperty(PersistentEntityRoot<T> root, String propertyName) {
        String originalPropertyName = propertyName;
        propertyName = resolveNativePropertyName(propertyName);
        if (By.ID.equals(propertyName)) {
            return root.id();
        }
        if (root.getPersistentEntity().getPropertyByName(propertyName) != null) {
            return root.get(propertyName);
        }
        // Look at association paths
        io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> property = findProperty(root, originalPropertyName);
        if (property != null) {
            return property;
        }
        Path<?> path = root;
        for (Iterator<String> iterator = StringUtils.splitOmitEmptyStrings(propertyName, '.').iterator(); path != null && iterator.hasNext(); ) {
            String next = iterator.next();
            if (iterator.hasNext()) {
                path = ((From<?, ?>) path).join(next);
            } else {
                try {
                    path = path.get(next);
                } catch (Exception e) {
                    // Ignore
                    path = null;
                }
            }
        }
        if (path == null) {
            throw new MatchFailedException("Cannot order by non-existent property: " + propertyName);
        }
        return path;
    }

    private void applyDistinct(PersistentEntityCriteriaQuery<Object> mainQuery) {
        findMatchPart(matches, QueryMatchId.DISTINCT)
            .ifPresent(text -> setDistinct(mainQuery));
    }

    private void applyLimit(PersistentEntityQuery<Object> query, MethodElement methodElement) {
        Optional<String> limit = findMatchPart(matches, QueryMatchId.LIMIT);
        Optional<String> first = findMatchPart(matches, QueryMatchId.FIRST);
        if (limit.isPresent()) {
            String text = limit.get();
            try {
                int max = StringUtils.isNotEmpty(text) ? Integer.parseInt(text) : 1;
                if (max > -1) {
                    query.limit(max);
                }
            } catch (NumberFormatException e) {
                throw new MatchFailedException("Invalid number specified to top: " + text);
            }
        } else if (first.isPresent()) {
            query.limit(1);
        } else {
            AnnotationValue<First> firstAnnotation = methodElement.getAnnotation(First.class);
            if (firstAnnotation != null) {
                query.limit(firstAnnotation.intValue().orElse(1));
            }
        }
    }

    private void applyPredicate(MethodMatchContext matchContext,
                                PersistentEntityCriteriaBuilder cb,
                                PersistentEntityRoot<Object> root,
                                PersistentEntityQuery<Object> entityQuery) {
        findMatchPart(matches, QueryMatchId.PREDICATE)
            .ifPresentOrElse(text -> applyPredicates(matchContext, text, matchContext.getParametersNotInRole(), root, entityQuery, cb),
                () -> applyPredicates(matchContext, matchContext.getParametersNotInRole(), root, entityQuery, cb));
    }

    private void applyProjection(MethodMatchContext matchContext,
                                 PersistentEntityCriteriaBuilder cb,
                                 PersistentEntityRoot<Object> root,
                                 PersistentEntityCriteriaQuery<Object> criteriaQuery) {
        findMatchPart(matches, QueryMatchId.PROJECTION)
            .ifPresentOrElse(text -> applyProjections(matchContext, text, root, criteriaQuery, cb),
                () -> applyProjections(matchContext, "", root, criteriaQuery, cb));
    }

    private Optional<String> findMatchPart(List<MethodNameParser.Match> matches, QueryMatchId id) {
        return matches.stream()
            .filter(match -> match.id() == id)
            .findFirst()
            .map(MethodNameParser.Match::part);
    }

    private <T> void applyPredicates(MethodMatchContext matchContext,
                                     String querySequence,
                                     List<ParameterElement> parameters,
                                     PersistentEntityRoot<T> root,
                                     PersistentEntityQuery<?> query,
                                     PersistentEntityCriteriaBuilder cb) {
        Iterator<ParameterElement> parametersIt = parameters.iterator();
        Predicate predicate = extractPredicates(querySequence, parametersIt, root, cb);
        predicate = applyMinScore(matchContext, cb, (PersistentEntityRoot<Object>) root, predicate, parametersIt);
        predicate = interceptPredicate(matchContext, List.of(), root, cb, predicate);
        if (predicate != null) {
            query.where(predicate);
        }
    }

    private <T> void applyPredicates(MethodMatchContext matchContext,
                                     List<ParameterElement> parameters,
                                     PersistentEntityRoot<T> root,
                                     PersistentEntityQuery<?> query,
                                     PersistentEntityCriteriaBuilder cb) {
        Predicate predicate = extractPredicates(parameters, root, cb);
        predicate = interceptPredicate(matchContext, List.of(), root, cb, predicate);
        if (predicate != null) {
            query.where(predicate);
        }
    }

    /**
     * Apply the distinct value.
     *
     * @param query The query
     * @param <T>   The query type
     */
    protected <T> void setDistinct(PersistentEntityCriteriaQuery<T> query) {
        if (query.isDistinct()) {
            throw new MatchFailedException("Distinct already specified!");
        }
        query.distinct(true);
    }

    @Override
    protected MethodMatchInfo build(MethodMatchContext matchContext) {

        MethodMatchSourcePersistentEntityCriteriaBuilderImpl cb = new MethodMatchSourcePersistentEntityCriteriaBuilderImpl(matchContext);

        List<AnnotationValue<Join>> joinSpecs = joinSpecsAtMatchContext(matchContext, true);

        SourcePersistentEntity persistentEntity = matchContext.getRootEntity();

        PersistentEntityCriteriaQuery<Object> criteriaQuery = createQuery(matchContext, cb, joinSpecs);

        FindersUtils.InterceptorMatch interceptorMatch = resolveReturnTypeAndInterceptor(matchContext);
        ClassElement resultType = interceptorMatch.returnType();
        ClassElement interceptorType = interceptorMatch.interceptor();

        boolean optimisticLock = ((AbstractPersistentEntityCriteriaQuery<?>) criteriaQuery).hasVersionRestriction();

        SourcePersistentEntityCriteriaQuery<?> query = (SourcePersistentEntityCriteriaQuery) criteriaQuery;
        MethodResult result = analyzeMethodResult(
            matchContext,
            query.getQueryResultTypeName(),
            persistentEntity.getClassElement(),
            interceptorMatch,
            false
        );

        PersistentPropertyPath embeddedSelection = findEmbeddedSelection(query);
        boolean dto = result.isDto() && embeddedSelection == null;
        ClassElement declaredReturnType = unwrapReactiveReturnType(matchContext.getReturnType());
        boolean searchResults = isSearchResults(declaredReturnType);
        boolean textScoreProjected = applySearchResultsProjectionIfNeeded(matchContext, cb, query, declaredReturnType);
        // the query leaves the order to the Pageable or Sort parameter, which falls back to the score when unsorted
        boolean scoreOrderedWhenUnsorted = textScoreProjected
            && query.getOrderList().isEmpty()
            && (matchContext.hasParameterInRole(TypeRole.SORT) || matchContext.hasParameterInRole(TypeRole.PAGEABLE));
        applyDtoProjectionIfNeeded(matchContext, query, result, persistentEntity, resultType, dto);

        final AnnotationMetadata annotationMetadata = matchContext.getMethodElement();
        QueryResult queryResult = criteriaQuery.build(annotationMetadata, matchContext.getQueryBuilder());

        ClassElement genericReturnType = matchContext.getReturnType();
        if (TypeUtils.isReactiveOrFuture(genericReturnType)) {
            genericReturnType = genericReturnType.getFirstTypeArgument().orElse(persistentEntity.getType());
        }
        QueryResult countQueryResult = buildCountQueryResultIfRequired(matchContext, cb, joinSpecs, annotationMetadata, genericReturnType);

        return new MethodMatchInfo(
            getOperationType(),
            result.resultType(),
            interceptorType
        )
            .dto(dto)
            .optimisticLock(optimisticLock)
            .resultDataType(embeddedSelection != null ? DataType.ENTITY : null)
            .optionalEmbeddedProjection(embeddedSelection != null && isOptional(embeddedSelection))
            .scoreOrderedWhenUnsorted(scoreOrderedWhenUnsorted)
            .vectorScore(searchResults && !textScoreProjected)
            .queryResult(queryResult)
            .countQueryResult(countQueryResult);
    }

    @Nullable
    private static PersistentPropertyPath findEmbeddedSelection(SourcePersistentEntityCriteriaQuery<?> query) {
        if (query.getSelection() instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> propertyPath
            && propertyPath.getProperty() instanceof Embedded) {
            return propertyPath.getPropertyPath();
        }
        return null;
    }

    // The projected embedded value can be absent when the embedded property, or any embedded property containing it, is optional
    private static boolean isOptional(PersistentPropertyPath propertyPath) {
        return propertyPath.getProperty().isOptional()
            || propertyPath.getAssociations().stream().anyMatch(PersistentProperty::isOptional);
    }

    private static ClassElement unwrapReactiveReturnType(ClassElement returnType) {
        if (!TypeUtils.isReactiveOrFuture(returnType)) {
            return returnType;
        }
        return returnType.getFirstTypeArgument().orElse(returnType);
    }

    private static boolean isSearchResults(ClassElement type) {
        String name = type.getName();
        return io.micronaut.data.model.search.SearchResults.class.getName().equals(name)
            || SearchResults.class.getName().equals(name);
    }

    /**
     * Projects the entity and its score for a {@code SearchResults} finder.
     *
     * @return True if the projected score is a text search relevance score
     */
    private boolean applySearchResultsProjectionIfNeeded(MethodMatchContext matchContext,
                                                         SourcePersistentEntityCriteriaBuilder cb,
                                                         SourcePersistentEntityCriteriaQuery<?> query,
                                                         ClassElement declaredReturnType) {
        if (!isSearchResults(declaredReturnType)) {
            return false;
        }
        List<MethodNameParser.Match> predicateMatches = matches.stream().filter(m -> m.id() == QueryMatchId.PREDICATE).toList();
        if (predicateMatches.isEmpty()) {
            throw new MatchFailedException("SearchResults query must include a Near, Within, Between or Search predicate");
        }
        Root<?> root = query.getRoots().iterator().next();
        VectorPredicate vectorPredicate = resolveVectorPredicate(predicateMatches);
        if (vectorPredicate == null) {
            TextPredicate textPredicate = resolveTextPredicate(((PersistentEntityRoot<?>) root).getPersistentEntity(), predicateMatches);
            if (textPredicate == null) {
                throw new MatchFailedException("Unable to resolve a vector or text search property for SearchResults query");
            }
            TextSearch textSearch = textSearch(matchContext, cb, (PersistentEntityRoot<Object>) root, textPredicate);
            List<Selection<?>> selections = new ArrayList<>();
            selections.add(root);
            selections.add(cb.searchScore(textSearch.fields(), textSearch.query(), textSearch.mode()).alias(TextSearchSupport.SCORE_ALIAS));
            // highlightable search fields are projected by default, where the store can highlight
            boolean highlight = declaredReturnType.getName().equals(io.micronaut.data.model.search.SearchResults.class.getName())
                && matchContext.getQueryBuilder().supportsSearchCapability(matchContext.getRootEntity(), SearchCapability.HIGHLIGHT);
            for (Expression<?> field : textSearch.fields()) {
                if (highlight && field instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> propertyPath
                    && TextSearchSupport.isHighlightable(propertyPath.getProperty())) {
                    selections.add(cb.searchHighlight(field, textSearch.query(), textSearch.mode())
                        .alias(TextSearchSupport.highlightAlias(propertyPath.getProperty().getName())));
                }
            }
            query.multiselect(selections);
            return true;
        }

        ParameterElement vectorElement = resolveVectorPredicateParameter(matchContext, vectorPredicate);
        String vectorPropertyName = vectorPredicate.propertyName();
        io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<Object> vectorPropertyExpression = findProperty((PersistentEntityRoot<Object>) root, vectorPropertyName);
        if (vectorPropertyExpression == null) {
            throw new MatchFailedException("Unable to resolve vector property path for SearchResults query: " + vectorPropertyName);
        }
        io.micronaut.data.model.PersistentPropertyPath propertyPath = io.micronaut.data.model.PersistentPropertyPath.of(
            vectorPropertyExpression.getAssociations(),
            vectorPropertyExpression.getProperty()
        );
        ParameterExpression<Vector> vectorParameter = cb.parameter(vectorElement, propertyPath);
        Expression<Double> scoreExpr = cb.function(VectorScoringDialectSupport.SCORE_FUNCTION, Double.class, vectorPropertyExpression, vectorParameter);
        query.multiselect(root, scoreExpr.alias("mn_score"));
        return false;
    }

    private void applyVectorScoreOrderIfNeeded(MethodMatchContext matchContext,
                                               PersistentEntityCriteriaBuilder cb,
                                               PersistentEntityRoot<Object> root,
                                               PersistentEntityCriteriaQuery<?> query) {
        if (matchContext.hasParameterInRole(TypeRole.SORT) || matchContext.hasParameterInRole(TypeRole.PAGEABLE)) {
            return;
        }
        List<MethodNameParser.Match> predicateMatches = matches.stream().filter(m -> m.id() == QueryMatchId.PREDICATE).toList();
        if (predicateMatches.isEmpty()) {
            return;
        }
        VectorPredicate vectorPredicate = resolveVectorPredicate(predicateMatches);
        if (vectorPredicate == null) {
            if (!isSearchResults(unwrapReactiveReturnType(matchContext.getReturnType()))) {
                return;
            }
            TextPredicate textPredicate = resolveTextPredicate(root.getPersistentEntity(), predicateMatches);
            if (textPredicate != null) {
                query.orderBy(cb.desc(textScoreExpression(matchContext, cb, root, textPredicate)));
            }
            return;
        }
        String vectorPropertyName = vectorPredicate.propertyName();
        io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<Object> vectorPropertyExpression = findProperty(root, vectorPropertyName);
        if (vectorPropertyExpression == null || !vectorPropertyExpression.getProperty().isAssignable(Vector.class)) {
            return;
        }
        ParameterElement vectorElement = resolveVectorPredicateParameter(matchContext, vectorPredicate);
        io.micronaut.data.model.PersistentPropertyPath propertyPath = io.micronaut.data.model.PersistentPropertyPath.of(
            vectorPropertyExpression.getAssociations(),
            vectorPropertyExpression.getProperty()
        );
        SourcePersistentEntityCriteriaBuilder scb = (SourcePersistentEntityCriteriaBuilder) cb;
        ParameterExpression<Vector> vectorParameter = scb.parameter(vectorElement, propertyPath);
        Expression<Double> scoreExpr = cb.function(VectorScoringDialectSupport.SCORE_FUNCTION, Double.class, vectorPropertyExpression, vectorParameter);
        query.orderBy(cb.asc(scoreExpr));
    }

    /**
     * A {@code Score} parameter following the predicate parameters of a method with a text predicate
     * restricts the relevance score: {@code searchByTitleSearch(String query, Score minScore)}.
     */
    @Nullable
    private Predicate applyMinScore(MethodMatchContext matchContext,
                                    PersistentEntityCriteriaBuilder cb,
                                    PersistentEntityRoot<Object> root,
                                    @Nullable Predicate predicate,
                                    Iterator<ParameterElement> remaining) {
        if (!remaining.hasNext()) {
            return predicate;
        }
        ParameterElement parameter = remaining.next();
        if (!parameter.getType().isAssignable(Score.class)) {
            return predicate;
        }
        List<MethodNameParser.Match> predicateMatches = matches.stream().filter(m -> m.id() == QueryMatchId.PREDICATE).toList();
        TextPredicate textPredicate = predicateMatches.isEmpty() ? null : resolveTextPredicate(root.getPersistentEntity(), predicateMatches);
        if (textPredicate == null) {
            throw new MatchFailedException("A Score parameter requires a Search predicate: " + matchContext.getMethodElement().getName());
        }
        if (containsDisjunction(predicate)) {
            // the restriction scores the first search predicate and is ANDed with the whole predicate, so it would drop the rows the other side of an Or matches
            throw new MatchFailedException("A Score parameter cannot restrict a predicate combined with Or, as it scores only the first Search predicate: "
                + matchContext.getMethodElement().getName());
        }
        Expression<Double> score = textScoreExpression(matchContext, cb, root, textPredicate);
        SourcePersistentEntityCriteriaBuilder scb = (SourcePersistentEntityCriteriaBuilder) cb;
        @SuppressWarnings("unchecked")
        Expression<Double> minScore = (Expression<Double>) (Expression<?>) scb.parameter(parameter, null);
        Predicate restriction = cb.greaterThanOrEqualTo(score, minScore);
        return predicate == null ? restriction : cb.and(predicate, restriction);
    }

    private static boolean containsDisjunction(@Nullable Object predicate) {
        if (predicate instanceof io.micronaut.data.model.jpa.criteria.impl.predicate.DisjunctionPredicate) {
            return true;
        }
        if (predicate instanceof io.micronaut.data.model.jpa.criteria.impl.predicate.ConjunctionPredicate conjunction) {
            return conjunction.getPredicates().stream().anyMatch(QueryCriteriaMethodMatch::containsDisjunction);
        }
        if (predicate instanceof io.micronaut.data.model.jpa.criteria.impl.predicate.NegatedPredicate negated) {
            return containsDisjunction(negated.getNegated());
        }
        return false;
    }

    /**
     * Builds the relevance score expression of the text predicate, binding the same query parameter the
     * predicate uses so the SQL renders one {@code to_tsquery(?)} per occurrence.
     */
    private Expression<Double> textScoreExpression(MethodMatchContext matchContext,
                                                   PersistentEntityCriteriaBuilder cb,
                                                   PersistentEntityRoot<Object> root,
                                                   TextPredicate textPredicate) {
        TextSearch textSearch = textSearch(matchContext, cb, root, textPredicate);
        return cb.searchScore(textSearch.fields(), textSearch.query(), textSearch.mode());
    }

    /**
     * Resolves the fields, the bound query parameter and the mode of the text predicate of a method.
     */
    private TextSearch textSearch(MethodMatchContext matchContext,
                                  PersistentEntityCriteriaBuilder cb,
                                  PersistentEntityRoot<Object> root,
                                  TextPredicate textPredicate) {
        List<ParameterElement> parameters = matchContext.getParametersNotInRole();
        if (textPredicate.parameterIndex() >= parameters.size()) {
            throw new ProcessingException(matchContext.getMethodElement(), "Text search predicate requires a String parameter");
        }
        ParameterElement queryElement = parameters.get(textPredicate.parameterIndex());
        List<Expression<?>> fields;
        if (textPredicate.propertyName().isEmpty()) {
            fields = Restrictions.Search.searchFields(root);
        } else {
            io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<Object> property = findProperty(root, textPredicate.propertyName());
            if (property == null) {
                throw new MatchFailedException("Unable to resolve search property path for SearchResults query: " + textPredicate.propertyName());
            }
            fields = List.of(property);
        }
        SourcePersistentEntityCriteriaBuilder scb = (SourcePersistentEntityCriteriaBuilder) cb;
        ParameterExpression<String> queryParameter = scb.parameter(queryElement, null);
        return new TextSearch(fields, queryParameter, textPredicate.mode());
    }

    /**
     * Resolves the first text search predicate of a {@code SearchResults} finder, the one its results are
     * scored and ordered by. A negated search predicate, such as {@code TitleNotSearch}, cannot rank the
     * results and is skipped; a finder whose only search predicates are negated is rejected.
     */
    @SuppressWarnings("StringSplitter")
    private @Nullable TextPredicate resolveTextPredicate(PersistentEntity entity, List<MethodNameParser.Match> predicateMatches) {
        String predicate = predicateMatches.getFirst().part();
        int parameterIndex = 0;
        boolean negated = false;
        for (String part : LOGICAL_OPERATOR_PATTERN.split(predicate)) {
            TextSearchSupport.SearchKeyword keyword = isPropertyEndingInSearchKeyword(entity, part) ? null : TextSearchSupport.parseKeyword(part);
            if (keyword != null) {
                String keywordProperty = keyword.propertyName();
                if (!keywordProperty.endsWith(NEGATION)) {
                    // the property name is empty, never null, for a keyword without a property
                    String propertyName = Objects.requireNonNull(NameUtils.decapitalize(keywordProperty));
                    return new TextPredicate(propertyName, keyword.mode(), parameterIndex);
                }
                negated = true;
            }
            parameterIndex += requiredParameters(part);
        }
        if (negated) {
            throw new MatchFailedException("A SearchResults finder cannot score its results by a negated search predicate: add a search predicate without Not to rank by, or return a List");
        }
        return null;
    }

    private ParameterElement resolveVectorPredicateParameter(MethodMatchContext matchContext, VectorPredicate vectorPredicate) {
        List<ParameterElement> parameters = matchContext.getParametersNotInRole();
        int parameterIndex = vectorPredicate.parameterIndex();
        if (parameterIndex >= parameters.size()) {
            throw new ProcessingException(matchContext.getMethodElement(), "Vector search predicate requires a Vector parameter");
        }
        ParameterElement parameter = parameters.get(parameterIndex);
        if (!parameter.getType().isAssignable(Vector.class)) {
            throw new ProcessingException(matchContext.getMethodElement(), "Vector search predicate requires a Vector parameter");
        }
        return parameter;
    }

    @SuppressWarnings("StringSplitter")
    private @Nullable VectorPredicate resolveVectorPredicate(List<MethodNameParser.Match> predicateMatches) {
        String predicate = predicateMatches.getFirst().part();
        int parameterIndex = 0;
        for (String part : LOGICAL_OPERATOR_PATTERN.split(predicate)) {
            if (part.endsWith("Near")) {
                return new VectorPredicate(NameUtils.decapitalize(part.substring(0, part.length() - 4)), parameterIndex);
            }
            if (part.endsWith("Within")) {
                return new VectorPredicate(NameUtils.decapitalize(part.substring(0, part.length() - 6)), parameterIndex);
            }
            if (part.endsWith("Between")) {
                return new VectorPredicate(NameUtils.decapitalize(part.substring(0, part.length() - 7)), parameterIndex);
            }
            parameterIndex += requiredParameters(part);
        }
        return null;
    }

    private int requiredParameters(String predicatePart) {
        Map.Entry<String, Restrictions.PropertyRestriction> bestMatch = null;
        for (Map.Entry<String, Restrictions.PropertyRestriction> entry : Restrictions.PROPERTY_RESTRICTIONS_MAP.entrySet()) {
            if (predicatePart.endsWith(entry.getKey())
                && (bestMatch == null || entry.getKey().length() > bestMatch.getKey().length())) {
                bestMatch = entry;
            }
        }
        return bestMatch == null ? 1 : bestMatch.getValue().getRequiredParameters();
    }

    private void applyDtoProjectionIfNeeded(MethodMatchContext matchContext,
                                            SourcePersistentEntityCriteriaQuery<?> query,
                                            MethodResult result,
                                            SourcePersistentEntity persistentEntity,
                                            ClassElement resultType,
                                            boolean dto) {
        if (!dto || result.isRuntimeDtoConversion()) {
            return;
        }
        List<SourcePersistentProperty> dtoProjectionProperties = getDtoProjectionProperties(persistentEntity, matchContext.getMethodElement(), resultType);
        if (dtoProjectionProperties.isEmpty()) {
            return;
        }
        Root<?> root = query.getRoots().iterator().next();
        List<Selection<?>> selectionList = dtoProjectionProperties.stream()
            .map(p -> {
                if (matchContext.getQueryBuilder() instanceof SqlQueryBuilder) {
                    return root.get(p.getName());
                }
                return root.get(p.getName()).alias(p.getName());
            })
            .collect(Collectors.toList());
        query.multiselect(selectionList);
    }

    private @Nullable QueryResult buildCountQueryResultIfRequired(MethodMatchContext matchContext,
                                                                  PersistentEntityCriteriaBuilder cb,
                                                                  List<AnnotationValue<Join>> joinSpecs,
                                                                  AnnotationMetadata annotationMetadata,
                                                                  ClassElement genericReturnType) {
        boolean isReturnsPage = matchContext.isTypeInRole(genericReturnType, TypeRole.PAGE)
            || matchContext.isTypeInRole(genericReturnType, TypeRole.CURSORED_PAGE);
        if (!isReturnsPage) {
            return null;
        }
        PersistentEntityCriteriaQuery<Object> countQuery = createDefaultCountQuery(matchContext, cb, joinSpecs);
        return countQuery.build(annotationMetadata, matchContext.getQueryBuilder());
    }

    private void applyOrderBy(String orderBy,
                              PersistentEntityRoot<?> root,
                              PersistentEntityQuery<?> query,
                              PersistentEntityCriteriaBuilder cb) {
        String[] orderDefItems = AND_OPERATOR_PATTERN.split(orderBy);
        List<Order> orders = new ArrayList<>(orderDefItems.length);
        for (String orderDef : orderDefItems) {
            String prop = NameUtils.decapitalize(orderDef);
            if (prop.endsWith("Desc")) {
                String propertyName = prop.substring(0, prop.length() - 4);
                orders.add(cb.desc(findOrderProperty(root, propertyName)));
            } else if (prop.endsWith("Asc")) {
                String propertyName = prop.substring(0, prop.length() - 3);
                orders.add(cb.asc(findOrderProperty(root, propertyName)));
            } else {
                orders.add(cb.asc(findOrderProperty(root, prop)));
            }
        }
        if (!orders.isEmpty()) {
            query.orderBy(orders);
        }
    }

    /**
     * Apply projections.
     *
     * @param matchContext The match context
     * @param projection   The projection
     * @param root         The root
     * @param query        The query
     * @param cb           The critria builder
     * @param <T>          The query type
     */
    private <T> void applyProjections(MethodMatchContext matchContext,
                                      String projection,
                                      PersistentEntityRoot<T> root,
                                      PersistentEntityCriteriaQuery<T> query,
                                      PersistentEntityCriteriaBuilder cb) {
        if (projection.isBlank()) {
            List<AnnotationValue<Projection>> selectAnnotations = matchContext.getMethodElement().getAnnotationValuesByType(Projection.class);
            List<Selection<?>> selections = new ArrayList<>(selectAnnotations.size());
            for (AnnotationValue<Projection> selectAnnotation : selectAnnotations) {
                selectAnnotation.stringValue().ifPresent(select ->  selections.add(findProperty(root, select)));
            }
            if (!selections.isEmpty()) {
                if (selectAnnotations.size() == 1) {
                    query.select((Selection<? extends T>) selections.getFirst());
                } else {
                    query.multiselect(selections);
                }
                return;
            }
        }
        applyProjections(projection, root, query, cb, matchContext.getReturnType().getSimpleName());
    }

    /**
     * Apply projections.
     *
     * @param projectionPart The projection
     * @param root           The root
     * @param query          The query
     * @param cb             The criteria builder
     * @param returnTypeName The returnTypeName
     * @param <T>            The entity type
     */
    protected <T> void applyProjections(String projectionPart,
                                        PersistentEntityRoot<T> root,
                                        PersistentEntityCriteriaQuery<T> query,
                                        PersistentEntityCriteriaBuilder cb,
                                        String returnTypeName) {
        List<Selection<?>> selectionList = findSelections(projectionPart, root, cb, returnTypeName);
        if (selectionList.isEmpty()) {
            return;
        }
        if (selectionList.size() == 1) {
            query.select((Selection<? extends T>) selectionList.iterator().next());
        } else {
            query.multiselect(selectionList);
        }
    }

    @Override
    protected DataMethod.OperationType getOperationType() {
        return DataMethod.OperationType.QUERY;
    }

    private record VectorPredicate(String propertyName, int parameterIndex) {
    }

    private record TextSearch(List<Expression<?>> fields, ParameterExpression<String> query, MatchMode mode) {
    }

    private record TextPredicate(String propertyName, MatchMode mode, int parameterIndex) {
    }

}
