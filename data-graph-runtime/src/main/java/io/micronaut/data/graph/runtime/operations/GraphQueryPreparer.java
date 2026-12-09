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

import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.util.clhm.ConcurrentLinkedHashMap;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.query.PathDirectionParameter;
import io.micronaut.data.graph.model.query.PathLimitParameter;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.graph.model.query.builder.GraphQueryBuilder;
import io.micronaut.data.graph.model.query.builder.LiteralMasker;
import io.micronaut.data.graph.runtime.GraphEntityMapper;
import io.micronaut.data.model.Limit;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.runtime.operations.internal.query.BindableParametersPreparedQuery;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prepares executable graph queries by binding parameters and rewriting runtime path depths, directions, sorting,
 * and pagination limits.
 *
 * @author graemerocher
 * @since 5.3.0
 */
final class GraphQueryPreparer {

    private static final int LIMIT_PATTERN_CACHE_SIZE = 256;
    private static final Pattern RETURN_CLAUSE = clause("RETURN");
    private static final Pattern ORDER_BY_CLAUSE = clause("ORDER\\s+BY");
    private static final Pattern SKIP_CLAUSE = clause("SKIP");
    private static final Pattern LIMIT_CLAUSE = clause("LIMIT");
    // Not after SKIP or OFFSET: LIMIT 1 is a part of SKIP 5 LIMIT 1
    private static final String NOT_AFTER_OFFSET = "(?<!\\b(?:SKIP|OFFSET) \\d{1,19}(?: ROWS)?)";
    private static final Pattern CRITERIA_DEPTH = Pattern.compile(Pattern.quote(PathQueryDefinition.CRITERIA_DEPTH_TOKEN) + "(\\d+)");

    private final GraphQueryBuilder queryBuilder;
    private final GraphEntityMapper mapper;
    private final RuntimeEntityRegistry runtimeEntityRegistry;
    private final AttributeConverterRegistry attributeConverterRegistry;
    // A limit comes from a method argument, so its patterns are bounded like the queries
    private final ConcurrentLinkedHashMap<String, Pattern> limitPatterns = new ConcurrentLinkedHashMap.Builder<String, Pattern>()
        .maximumWeightedCapacity(LIMIT_PATTERN_CACHE_SIZE)
        .build();
    private volatile int maxPathDepth = GraphOperationsConfiguration.DEFAULT_MAX_PATH_DEPTH;

    GraphQueryPreparer(GraphQueryBuilder queryBuilder,
                       GraphEntityMapper mapper,
                       RuntimeEntityRegistry runtimeEntityRegistry,
                       AttributeConverterRegistry attributeConverterRegistry) {
        this.queryBuilder = queryBuilder;
        this.mapper = mapper;
        this.runtimeEntityRegistry = runtimeEntityRegistry;
        this.attributeConverterRegistry = attributeConverterRegistry;
    }

    void setMaxPathDepth(int maxPathDepth) {
        this.maxPathDepth = maxPathDepth;
    }

    int getMaxPathDepth() {
        return maxPathDepth;
    }

    Map<String, Object> encodeParameters(Map<String, Object> parameters, Function<Object, Object> encoder) {
        Map<String, Object> encoded = new LinkedHashMap<>();
        parameters.forEach((k, v) -> encoded.put(k, v == null ? null : encoder.apply(v)));
        return encoded;
    }

    AbstractGraphRepositoryOperations.GraphQuery prepare(PreparedQuery<?, ?> preparedQuery,
                                                         boolean applyLimits,
                                                         Function<Class<?>, RuntimePersistentEntity<?>> entityResolver,
                                                         SortAndLimitAppender sortAndLimitAppender) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        if (preparedQuery instanceof BindableParametersPreparedQuery<?, ?> bindable) {
            bindable.bindParameters(new GraphMapBinder(runtimeEntityRegistry, mapper, attributeConverterRegistry, parameters));
        }
        StringBuilder query = new StringBuilder(checkCriteriaDepths(preparedQuery.getQuery()));
        int limitIndex = preparedQuery.getAnnotationMetadata().intValue(PathLimitParameter.class).orElse(-1);
        int tokenPosition = query.indexOf(PathQueryDefinition.PATH_LIMIT_TOKEN);
        if (tokenPosition >= 0) {
            if (limitIndex < 0) {
                throw new DataAccessException("Path query has no @PathLimit argument: " + query);
            }
            Object limit = preparedQuery.getParameterArray()[limitIndex];
            int depth = limit instanceof Number number ? number.intValue() : -1;
            if (depth < 1) {
                throw new IllegalArgumentException("The @PathLimit argument must be at least 1, was: " + limit);
            }
            if (depth > maxPathDepth) {
                // A variable-length path visits every path up to its depth, so a caller-supplied depth is capped
                throw new IllegalArgumentException("The @PathLimit argument " + depth + " is larger than "
                    + GraphOperationsConfiguration.PREFIX + ".max-path-depth (" + maxPathDepth + ")");
            }
            // A query that matches its path twice has the token twice
            while (tokenPosition >= 0) {
                query.replace(tokenPosition, tokenPosition + PathQueryDefinition.PATH_LIMIT_TOKEN.length(), String.valueOf(depth));
                tokenPosition = query.indexOf(PathQueryDefinition.PATH_LIMIT_TOKEN, tokenPosition);
            }
        }
        replaceAll(query, PathQueryDefinition.MAX_PATH_DEPTH_TOKEN, String.valueOf(maxPathDepth));
        applyDirection(preparedQuery, query);
        if (applyLimits && !preparedQuery.isCount()) {
            checkOffsetPageable(preparedQuery.getPageable());
            RuntimePersistentEntity<?> entity = entityResolver.apply(preparedQuery.getRootEntity());
            sortAndLimitAppender.append(query, entity, preparedQuery.getSort(), unrenderedLimit(preparedQuery, query));
        }
        return new AbstractGraphRepositoryOperations.GraphQuery(query.toString(), parameters);
    }

    static void checkOffsetPageable(Pageable pageable) {
        if (pageable.getMode() != Pageable.Mode.OFFSET) {
            throw new UnsupportedOperationException("Graph repositories do not support cursored pagination: return a Page and pass an offset Pageable instead of a CursoredPage or CursoredPageable");
        }
    }

    void appendSortAndLimit(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort, Limit limit) {
        if (sort != null && sort.isSorted()) {
            appendSort(query, entity, sort);
        }
        if (limit != null && limit.isLimited()) {
            String masked = maskedWithoutTrailingComment(query);
            // A WITH clause may limit what it carries, as the shortest of the paths up to a depth; the final RETURN may not
            int returnIndex = lastClause(masked, RETURN_CLAUSE, -1);
            if (lastClause(masked, LIMIT_CLAUSE, returnIndex) >= 0 || lastClause(masked, SKIP_CLAUSE, returnIndex) >= 0) {
                throw new DataAccessException("Cannot page the query [" + query + "]: it declares SKIP or LIMIT itself");
            }
            query.append(queryBuilder.buildLimitAndOffset(limit.maxResults(), limit.offset()));
        }
    }

    private static void replaceAll(StringBuilder query, String token, String value) {
        int position = query.indexOf(token);
        while (position >= 0) {
            query.replace(position, position + token.length(), value);
            position = query.indexOf(token, position + value.length());
        }
    }

    private String checkCriteriaDepths(String query) {
        if (!query.contains(PathQueryDefinition.CRITERIA_DEPTH_TOKEN)) {
            return query;
        }
        return CRITERIA_DEPTH.matcher(query).replaceAll(match -> {
            // A criterion takes its depth at runtime, possibly from a request, so it is capped like a @PathLimit argument
            int depth = Integer.parseInt(match.group(1));
            if (depth > maxPathDepth) {
                throw new IllegalArgumentException("The depth " + depth + " of a graph criterion is larger than "
                    + GraphOperationsConfiguration.PREFIX + ".max-path-depth (" + maxPathDepth + ")");
            }
            return match.group(1);
        });
    }

    private Limit unrenderedLimit(PreparedQuery<?, ?> preparedQuery, StringBuilder query) {
        Limit limit = preparedQuery.getQueryLimit();
        return limit.isLimited() && !preparedQuery.isRawQuery() && rendersLimit(query, limit) ? Limit.UNLIMITED : limit;
    }

    private boolean rendersLimit(StringBuilder query, Limit limit) {
        String masked = LiteralMasker.mask(query.toString());
        // A whole clause, as LIMIT 1 is a part of LIMIT 10 and of SKIP 5 LIMIT 1, after the final RETURN
        Matcher clause = limitClausePattern(limit).matcher(masked);
        int returnIndex = lastClause(masked, RETURN_CLAUSE, -1);
        int index = -1;
        while (clause.find()) {
            index = clause.start();
        }
        return index > returnIndex;
    }

    private Pattern limitClausePattern(Limit limit) {
        String clause = limitClause(limit);
        return limitPatterns.computeIfAbsent(clause, c -> Pattern.compile(NOT_AFTER_OFFSET + Pattern.quote(c) + "(?!\\w)"));
    }

    private String limitClause(Limit limit) {
        return queryBuilder.buildLimitAndOffset(limit.maxResults(), limit.offset());
    }

    static void applyDirection(PreparedQuery<?, ?> preparedQuery, StringBuilder query) {
        int left = query.indexOf(PathQueryDefinition.PATH_LEFT_TOKEN);
        if (left < 0) {
            return;
        }
        AnnotationValue<PathDirectionParameter> parameter = preparedQuery.getAnnotationMetadata().getAnnotation(PathDirectionParameter.class);
        if (parameter == null) {
            throw new DataAccessException("Path query has no @PathDirection argument: " + query);
        }
        Object[] parameters = preparedQuery.getParameterArray();
        int index = parameter.intValue().orElse(-1);
        if (index < 0 || index >= parameters.length) {
            throw new DataAccessException("Path query has no @PathDirection argument at index " + index + ": " + query);
        }
        Object argument = parameters[index];
        if (!(argument instanceof Direction direction)) {
            throw new DataAccessException("The @PathDirection argument must be a Direction, was: " + argument);
        }
        if (direction == Direction.UNDIRECTED && parameter.booleanValue("outgoingIfUndirected").orElse(false)) {
            direction = Direction.OUTGOING;
        }
        String leftArrow = direction == Direction.INCOMING ? "<-" : "-";
        String rightArrow = direction == Direction.OUTGOING ? "->" : "-";
        while (left >= 0) {
            query.replace(left, left + PathQueryDefinition.PATH_LEFT_TOKEN.length(), leftArrow);
            left = query.indexOf(PathQueryDefinition.PATH_LEFT_TOKEN);
        }
        int right = query.indexOf(PathQueryDefinition.PATH_RIGHT_TOKEN);
        while (right >= 0) {
            query.replace(right, right + PathQueryDefinition.PATH_RIGHT_TOKEN.length(), rightArrow);
            right = query.indexOf(PathQueryDefinition.PATH_RIGHT_TOKEN);
        }
    }

    private void appendSort(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort) {
        boolean rootQuery = query.indexOf("MATCH (" + CypherQueryBuilder.ROOT) == 0;
        if (!rootQuery) {
            throw new DataAccessException("Cannot apply the sort " + sort.getOrderBy() + " to the query [" + query + "]: it does not match the root node as " + CypherQueryBuilder.ROOT);
        }
        // The ordering the query declares takes precedence, and SKIP and LIMIT stay last
        String masked = maskedWithoutTrailingComment(query);
        int returnIndex = lastClause(masked, RETURN_CLAUSE, -1);
        int tailIndex = lastClause(masked, SKIP_CLAUSE, returnIndex);
        int limitIndex = lastClause(masked, LIMIT_CLAUSE, returnIndex);
        if (tailIndex < 0 || (limitIndex >= 0 && limitIndex < tailIndex)) {
            tailIndex = limitIndex;
        }
        String tail = tailIndex < 0 ? "" : " " + query.substring(tailIndex);
        if (tailIndex >= 0) {
            // A comment ahead of the tail goes, as a line comment would swallow what is appended
            query.setLength(masked.substring(0, tailIndex).stripTrailing().length());
        }
        query.append(lastClause(masked, ORDER_BY_CLAUSE, returnIndex) >= 0 ? ", " : " ORDER BY ");
        appendOrderItems(query, entity, sort);
        query.append(tail);
    }

    private static Pattern clause(String keyword) {
        return Pattern.compile("(?<![.$\\w])(?<!\\bAS\\s{1,8})" + keyword + "(?!\\w)", Pattern.CASE_INSENSITIVE);
    }

    private static String maskedWithoutTrailingComment(StringBuilder query) {
        String masked = LiteralMasker.mask(query.toString()).stripTrailing();
        query.setLength(masked.length());
        return masked;
    }

    private static int lastClause(String masked, Pattern clause, int after) {
        Matcher matcher = clause.matcher(masked);
        int index = -1;
        while (matcher.find()) {
            index = matcher.start();
        }
        return index > after ? index : -1;
    }

    private void appendOrderItems(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort) {
        Iterator<Sort.Order> iterator = sort.getOrderBy().iterator();
        while (iterator.hasNext()) {
            Sort.Order order = iterator.next();
            RuntimePersistentProperty<?> property = sortProperty(entity, order.getProperty());
            String expression = property == entity.getIdentity() && GraphEntities.isNativeId(property)
                ? queryBuilder.rootIdentityExpression(property)
                : CypherQueryBuilder.ROOT + "." + GraphEntities.escapeName(property.getPersistedName());
            if (order.isIgnoreCase()) {
                expression = "toLower(" + expression + ")";
            }
            query.append(expression).append(order.isAscending() ? " ASC" : " DESC");
            if (iterator.hasNext()) {
                query.append(", ");
            }
        }
    }

    private RuntimePersistentProperty<?> sortProperty(RuntimePersistentEntity<?> entity, String name) {
        RuntimePersistentProperty<?> property = entity.getPropertyByName(name);
        if (property == null && entity.hasIdentity() && entity.getIdentity().getName().equals(name)) {
            property = entity.getIdentity();
        }
        if (property == null) {
            throw new IllegalArgumentException("Cannot sort on non-existent property: " + name);
        }
        return property;
    }

    @FunctionalInterface
    interface SortAndLimitAppender {

        void append(StringBuilder query, RuntimePersistentEntity<?> entity, Sort sort, Limit limit);
    }
}
