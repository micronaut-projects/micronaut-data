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
package io.micronaut.data.graph.model.query.builder;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.data.annotation.Join;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.criteria.DynamicPropertyExpression;
import io.micronaut.data.graph.model.criteria.GraphExpressionVisitor;
import io.micronaut.data.graph.model.criteria.GraphPredicateVisitor;
import io.micronaut.data.graph.model.criteria.RelatedPredicate;
import io.micronaut.data.graph.model.GraphIndex;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.jpa.criteria.IExpression;
import io.micronaut.data.model.jpa.criteria.IPredicate;
import io.micronaut.data.model.jpa.criteria.ISelection;
import io.micronaut.data.model.jpa.criteria.PersistentAssociationPath;
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot;
import io.micronaut.data.model.jpa.criteria.PersistentEntitySubquery;
import io.micronaut.data.model.jpa.criteria.impl.DefaultOrder;
import io.micronaut.data.model.jpa.criteria.impl.ExpressionVisitor;
import io.micronaut.data.model.jpa.criteria.impl.IParameterExpression;
import io.micronaut.data.model.jpa.criteria.impl.SelectionVisitor;
import io.micronaut.data.model.jpa.criteria.impl.expression.BinaryExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.CastExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.CurrentTemporalExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.FunctionExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.IdExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.SubqueryExpression;
import io.micronaut.data.model.jpa.criteria.impl.expression.UnaryExpression;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ConjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.DisjunctionPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.ExistsSubqueryPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.InPredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.LikePredicate;
import io.micronaut.data.model.jpa.criteria.impl.predicate.NegatedPredicate;
import io.micronaut.data.model.jpa.criteria.impl.selection.AliasedSelection;
import io.micronaut.data.model.jpa.criteria.impl.selection.CompoundSelection;
import io.micronaut.data.model.query.BindingParameter;
import io.micronaut.data.model.query.JoinPath;
import io.micronaut.data.model.query.builder.QueryParameterBinding;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.query.impl.AdvancedPredicateVisitor;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.jspecify.annotations.Nullable;

import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Builds Cypher queries for graph repositories at compile time.
 *
 * <p>The root node is bound to the variable {@code n}. Criteria on associations add relationship
 * patterns to the {@code MATCH} clause, and fetch joins add an {@code OPTIONAL MATCH} per association
 * whose results are collected into a column named {@code j_<association>}.
 * Parameters are rendered as {@code $p<index>}.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@Introspected
public class CypherQueryBuilder implements GraphQueryBuilder {

    /**
     * The variable of the root node.
     */
    public static final String ROOT = "n";
    /**
     * The prefix of a column that holds the collected values of a fetch join.
     */
    public static final String JOIN_COLUMN_PREFIX = "j_";
    /**
     * The column holding the relationships of types the entity does not declare.
     */
    public static final String DYNAMIC_RELATIONSHIPS_COLUMN = "d_relationships";
    /**
     * The key of the relationship type in a collected dynamic relationship map.
     */
    public static final String DYNAMIC_TYPE_KEY = "type";
    /**
     * The key of the relationship in a collected relationship entity map.
     */
    public static final String REL_KEY = "rel";
    /**
     * The key of the target node in a collected relationship entity map.
     */
    public static final String NODE_KEY = "node";
    /**
     * The key of the nested relationships, by property name, in a node collected with the relationships of its own.
     */
    public static final String NESTED_KEY = "nested";
    /**
     * The parameter name prefix.
     */
    public static final String PARAMETER_PREFIX = "p";
    /**
     * The variable of a path.
     */
    public static final String PATH = "p";
    /**
     * The variable of the start node of a path or relationship query.
     */
    public static final String PATH_START = "s";
    /**
     * The variable of the end node of a path or relationship query.
     */
    public static final String PATH_END = "e";
    /**
     * The variable of a relationship in a relationship query.
     */
    public static final String PATH_RELATIONSHIP = "r";
    /**
     * The column holding the start node of a returned relationship.
     */
    public static final String RELATIONSHIP_FROM = "f";
    /**
     * The column holding the end node of a returned relationship.
     */
    public static final String RELATIONSHIP_TO = "t";
    /**
     * The parameter holding an identifier in runtime write queries.
     */
    public static final String ID_PARAMETER = "id";
    /**
     * The prefix of the parameters holding property values in runtime write queries.
     */
    public static final String VALUE_PARAMETER_PREFIX = "v";
    /**
     * The parameter holding the identifier of the owner in a link query.
     */
    public static final String LINK_FROM_PARAMETER = "from";
    /**
     * The parameter holding the identifier of the target in a link query.
     */
    public static final String LINK_TO_PARAMETER = "to";
    /**
     * The parameter holding the version an entity was read with in versioned writes.
     */
    public static final String VERSION_PARAMETER = "version";
    /**
     * The parameter holding the rows of a batched node write.
     */
    public static final String ROWS_PARAMETER = "rows";
    /**
     * The key of the position of a node in the row of a batched write, and the column returning it.
     */
    public static final String ROW_POSITION = "position";
    /**
     * The key of the properties of a node in the row of a batched write.
     */
    public static final String ROW_PROPERTIES = "properties";
    static final String WITH = " WITH ";
    static final String OPTIONAL_MATCH = " OPTIONAL MATCH ";
    static final String INNER_MATCH = " MATCH ";
    static final String WITH_DISTINCT = " WITH DISTINCT ";
    static final String CLOSE_AS = ") AS ";
    static final String AND = " AND ";
    static final String WHERE = " WHERE ";
    static final String RETURN = " RETURN ";
    private static final String DISTINCT = "DISTINCT ";
    private static final String TO_LOWER = "toLower(";
    /**
     * A function name, optionally qualified by a namespace, as in {@code apoc.text.join}.
     */
    private static final java.util.regex.Pattern FUNCTION_NAME = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*+(?:\\.[A-Za-z_][A-Za-z0-9_]*+)*+");
    private static final String RESULT = "result";
    private static final String MATCH_OPEN = "MATCH (";
    private static final String NOT_OPEN = "NOT (";
    private static final String CLOSE_WHERE = ") WHERE ";
    private static final String RETURN_COUNT = " RETURN count(*) AS result";
    private static final String CLOSE_AS_RESULT = ") AS result";
    private static final String SET = " SET ";
    private static final String CREATE_OPEN = "CREATE (";
    private static final String COUNT_OPEN = "count(";
    private static final String DETACH_DELETE = " DETACH DELETE ";
    private static final String EXISTING = "existing";
    private static final String LOCK_PROPERTY = GraphEntities.LOCK_PROPERTY;
    private static final String ROW = "row";
    private static final String UNWIND_ROWS = "UNWIND $" + ROWS_PARAMETER + " AS " + ROW + " ";
    private static final String LINK_FROM = "a";
    private static final String LINK_TO = "b";
    private static final String NOT_EQUAL_PARAMETER = " <> $";

    @Override
    public @Nullable QueryResult buildInsert(AnnotationMetadata repositoryMetadata, InsertQueryDefinition definition) {
        // Inserts are created at runtime from the entity and its relationships
        return null;
    }

    @Override
    public QueryResult buildSelect(AnnotationMetadata annotationMetadata, SelectQueryDefinition definition) {
        QueryState state = new QueryState(definition.persistentEntity(), definition.getJoinPaths());
        String where = renderWhere(definition.predicate(), state);

        SelectionRenderer selectionRenderer = new SelectionRenderer(state);
        Selection<?> selection = definition.selection();
        if (selection instanceof ISelection<?> iSelection) {
            iSelection.visitSelection(selectionRenderer);
        } else if (selection != null) {
            throw new IllegalStateException("Unsupported selection type: " + selection.getClass().getName());
        } else {
            selectionRenderer.entity = true;
        }
        requireInnerJoins(state, !selectionRenderer.entity);
        if (definition.root() instanceof PersistentEntityRoot<?> root) {
            requireDeclaredInnerJoins(state, root.getPersistentJoins());
        }
        // A pattern added only to sort by must not remove the nodes that do not have the relationship
        state.sealRequiredPatterns();
        List<OrderItem> orders = renderOrders(definition.order(), state);

        StringBuilder query = new StringBuilder();
        appendMatch(query, state, where);
        appendReturn(query, state, selectionRenderer, definition.isDistinct(), orders);
        String orderBy = CypherFragments.orderByClause(orders);
        if (!orderBy.isEmpty()) {
            query.append(" ORDER BY ").append(orderBy);
        }
        if (definition.offset() > 0 || definition.limit() > 0) {
            query.append(buildLimitAndOffset(definition.limit(), Math.max(definition.offset(), 0)));
        } else if (selectionRenderer.literal) {
            // An existence check needs a single row
            query.append(" LIMIT 1");
        }
        return QueryResult.of(query.toString(), List.of(query.toString()), state.parameterBindings, state.additionalRequiredParameters);
    }

    private void appendReturn(StringBuilder query, QueryState state, SelectionRenderer selectionRenderer, boolean distinct, List<OrderItem> orders) {
        List<String> carried = List.of();
        if (state.hasPatterns() && (selectionRenderer.entity || selectionRenderer.rootOnly)) {
            carried = CypherFragments.appendDistinctRoot(query, orders);
        }
        List<String> joinColumns = List.of();
        if (selectionRenderer.entity) {
            joinColumns = appendFetchJoins(query, state, carried);
            appendDynamicRelationships(query, state.entity, joinColumns, carried);
        }
        query.append(RETURN);
        // The rows of an entity query already hold one root node each
        if (distinct && !selectionRenderer.entity) {
            requireProjectedOrders(selectionRenderer, orders);
            query.append(DISTINCT);
        }
        if (selectionRenderer.entity) {
            query.append(ROOT);
            for (String joinColumn : joinColumns) {
                query.append(", ").append(joinColumn);
            }
        } else {
            query.append(selectionRenderer.out);
        }
    }

    /**
     * {@code RETURN DISTINCT} can only sort by what it returns: an order must be a returned expression, or the lower
     * case of one, which is then sorted by the lower case of its alias.
     *
     * @param selectionRenderer The selection
     * @param orders            The orders of the query
     */
    private static void requireProjectedOrders(SelectionRenderer selectionRenderer, List<OrderItem> orders) {
        for (OrderItem order : orders) {
            if (order.alias != null || !matchProjectedOrder(selectionRenderer.items, order)) {
                throw new IllegalArgumentException("A distinct graph query can only be ordered by a returned value, found: " + order.expression);
            }
        }
    }

    private static boolean matchProjectedOrder(List<ProjectedItem> items, OrderItem order) {
        String expression = order.expression;
        for (ProjectedItem item : items) {
            if (item.expression().equals(expression)) {
                return true;
            }
        }
        if (expression.startsWith(TO_LOWER) && expression.endsWith(")")) {
            String lowered = expression.substring(TO_LOWER.length(), expression.length() - 1);
            for (ProjectedItem item : items) {
                if (item.expression().equals(lowered)) {
                    order.alias = TO_LOWER + item.alias() + ")";
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public QueryResult buildUpdate(AnnotationMetadata annotationMetadata, UpdateQueryDefinition definition) {
        rejectReturning(definition.returningSelection());
        QueryState state = new QueryState(definition.persistentEntity(), definition.getJoinPaths());
        String where = renderWhere(definition.predicate(), state);
        requireInnerJoins(state, true);
        StringBuilder sets = new StringBuilder();
        Iterator<Map.Entry<String, Object>> iterator = definition.propertiesToUpdate().entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Object> entry = iterator.next();
            PersistentProperty property = state.entity.getPropertyByName(entry.getKey());
            if (property == null) {
                property = state.entity.getIdentity();
            }
            if (property == null || !property.getName().equals(entry.getKey())) {
                throw new IllegalArgumentException("Cannot update non-existent property: " + entry.getKey());
            }
            io.micronaut.data.model.PersistentPropertyPath propertyPath = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), property);
            sets.append(ROOT).append('.').append(GraphEntities.escapeName(GraphEntities.propertyName(property))).append(" = ");
            ExpressionRenderer renderer = new ExpressionRenderer(state, sets);
            switch (entry.getValue()) {
                case BindingParameter bindingParameter -> renderer.appendParameter(bindingParameter, propertyPath, propertyPath);
                case Expression<?> expression -> renderer.appendExpression(expression, propertyPath);
                case null, default -> sets.append(asLiteral(entry.getValue()));
            }
            if (iterator.hasNext()) {
                sets.append(", ");
            }
        }
        StringBuilder query = new StringBuilder();
        appendMatch(query, state, where);
        if (state.hasPatterns()) {
            query.append(WITH_DISTINCT).append(ROOT);
        }
        query.append(SET).append(sets).append(" RETURN count(*)");
        return QueryResult.of(query.toString(), List.of(query.toString()), state.parameterBindings, state.additionalRequiredParameters);
    }

    @Override
    public QueryResult buildDelete(AnnotationMetadata annotationMetadata, DeleteQueryDefinition definition) {
        rejectReturning(definition.returningSelection());
        QueryState state = new QueryState(definition.persistentEntity(), definition.getJoinPaths());
        String where = renderWhere(definition.predicate(), state);
        requireInnerJoins(state, true);
        StringBuilder query = new StringBuilder();
        appendMatch(query, state, where);
        if (state.hasPatterns()) {
            query.append(WITH_DISTINCT).append(ROOT);
        }
        query.append(DETACH_DELETE).append(ROOT).append(" RETURN count(*)");
        return QueryResult.of(query.toString(), List.of(query.toString()), state.parameterBindings, state.additionalRequiredParameters);
    }

    private static void rejectReturning(@Nullable Selection<?> returningSelection) {
        if (returningSelection != null) {
            throw new IllegalArgumentException("Returning updates and deletes are not supported by graph repositories");
        }
    }

    /**
     * An inner join keeps only the nodes that have the relationship, and needs a pattern of its own if no criterion adds one.
     * Fetch joins add theirs when an entity is returned, other selections have to add it here.
     *
     * @param state        The state
     * @param includeFetch Whether inner fetch joins need a pattern too
     */
    private static void requireInnerJoins(QueryState state, boolean includeFetch) {
        for (JoinPath joinPath : state.joinPaths) {
            switch (joinPath.getJoinType()) {
                case RIGHT, RIGHT_FETCH, OUTER, OUTER_FETCH ->
                    throw new IllegalArgumentException("Graph repositories only support LEFT and INNER joins, found: " + joinPath.getJoinType() + " on " + joinPath.getPath());
                case INNER -> state.resolveVariable(List.of(joinPath.getAssociationPath()));
                case INNER_FETCH -> {
                    if (includeFetch) {
                        state.resolveVariable(List.of(joinPath.getAssociationPath()));
                    }
                }
                default -> {
                    // Optional
                }
            }
        }
    }

    /**
     * The join paths report an inner join outside the selection as a default join, which is fine for SQL where
     * a default join is an inner one but optional here, so counts and scalar projections check the declared joins.
     *
     * @param state The state
     * @param joins The declared joins
     */
    private static void requireDeclaredInnerJoins(QueryState state, Collection<? extends PersistentAssociationPath<?, ?>> joins) {
        for (PersistentAssociationPath<?, ?> join : joins) {
            if (join.getAssociationJoinType() == Join.Type.INNER) {
                state.resolveVariable(join.asPath());
            }
            requireDeclaredInnerJoins(state, join.getPersistentJoins());
        }
    }

    /**
     * Builds the query that finds a node by its identifier, bound to the parameter {@code $id}.
     *
     * @param entity The entity
     * @return The query
     */
    @Override
    public String buildFindByIdQuery(PersistentEntity entity) {
        StringBuilder query = new StringBuilder(MATCH_OPEN + ROOT + labelExpression(entity) + CLOSE_WHERE
            + identityExpression(entity.getIdentity(), ROOT) + " = $" + ID_PARAMETER);
        List<String> columns = new ArrayList<>();
        appendDynamicRelationships(query, entity, columns, List.of());
        query.append(RETURN).append(ROOT);
        for (String column : columns) {
            query.append(", ").append(column);
        }
        return query.toString();
    }

    /**
     * Builds the query that finds all nodes of an entity.
     *
     * @param entity The entity
     * @return The query
     */
    @Override
    public String buildFindAllQuery(PersistentEntity entity) {
        StringBuilder query = new StringBuilder(MATCH_OPEN + ROOT + labelExpression(entity) + ")");
        List<String> columns = new ArrayList<>();
        appendDynamicRelationships(query, entity, columns, List.of());
        query.append(RETURN).append(ROOT);
        for (String column : columns) {
            query.append(", ").append(column);
        }
        return query.toString();
    }

    /**
     * Builds the query that counts all nodes of an entity.
     *
     * @param entity The entity
     * @return The query
     */
    @Override
    public String buildCountAllQuery(PersistentEntity entity) {
        return MATCH_OPEN + ROOT + labelExpression(entity) + ") RETURN count(" + ROOT + CLOSE_AS_RESULT;
    }

    /**
     * Builds the query that writes a node. The property values are bound to {@code $v0}, {@code $v1} and so on,
     * in the order of the given names, and the identifier to {@code $id}. The query returns the identifier as {@code id}.
     *
     * <ul>
     *     <li>A database-assigned identifier that is not set yet creates the node.</li>
     *     <li>A database-assigned identifier that is set updates the existing node.</li>
     *     <li>An assigned identifier merges the node on it.</li>
     * </ul>
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties to write
     * @param idPresent     Whether the identifier is set
     * @return The query
     */
    @Override
    public String buildWriteNodeQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent) {
        PersistentProperty identity = entity.hasIdentity() ? entity.getIdentity() : null;
        String labels = labelExpression(entity);
        StringBuilder query = new StringBuilder();
        boolean nativeId = identity != null && GraphEntities.isNativeId(identity);
        if (identity == null || (nativeId && !idPresent)) {
            query.append(CREATE_OPEN).append(ROOT).append(labels).append(')');
        } else if (nativeId) {
            query.append(MATCH_OPEN).append(ROOT).append(labels).append(CLOSE_WHERE)
                .append(identityExpression(identity, ROOT)).append(" = $").append(ID_PARAMETER);
        } else {
            query.append("MERGE (").append(ROOT).append(labels).append(" {")
                .append(GraphEntities.escapeName(GraphEntities.propertyName(identity))).append(": $").append(ID_PARAMETER).append("})");
        }
        appendSetProperties(query, ROOT, propertyNames);
        query.append(RETURN);
        if (identity == null) {
            query.append("null");
        } else {
            query.append(identityExpression(identity, ROOT));
        }
        return query.append(" AS ").append(ID_PARAMETER).toString();
    }

    /**
     * Builds the query that links two nodes with a relationship of a type the owner does not declare. {@code MERGE}
     * keeps saving the owner again from duplicating the relationship.
     *
     * @param owner  The entity of the owning node
     * @param target The entity of the target node
     * @param type   The relationship type
     * @return The query
     */
    @Override
    public String buildDynamicLinkQuery(PersistentEntity owner, PersistentEntity target, String type) {
        return MATCH_OPEN + LINK_FROM + labelExpression(owner) + "), (" + LINK_TO + labelExpression(target) + CLOSE_WHERE
            + identityExpression(owner.getIdentity(), LINK_FROM) + " = $" + LINK_FROM_PARAMETER + AND
            + identityExpression(target.getIdentity(), LINK_TO) + " = $" + LINK_TO_PARAMETER
            + " MERGE (" + LINK_FROM + ")-[" + PATH_RELATIONSHIP + ":" + GraphEntities.escapeName(type) + "]->(" + LINK_TO + ")"
            + " RETURN null AS " + ID_PARAMETER;
    }

    @Override
    public String buildAddLabelsQuery(PersistentEntity entity, List<String> labels) {
        StringBuilder query = new StringBuilder(MATCH_OPEN).append(ROOT).append(labelExpression(entity)).append(CLOSE_WHERE)
            .append(identityExpression(entity.getIdentity(), ROOT)).append(" = $").append(ID_PARAMETER)
            .append(SET).append(ROOT);
        for (String label : labels) {
            query.append(':').append(GraphEntities.escapeName(label));
        }
        return query.append(RETURN_COUNT).toString();
    }

    @Override
    public String buildDeleteAllQuery(PersistentEntity entity) {
        return MATCH_OPEN + ROOT + labelExpression(entity) + ") DETACH DELETE " + ROOT + RETURN_COUNT;
    }

    /**
     * Builds the query that deletes a node by its identifier, bound to {@code $id}, with its relationships.
     *
     * @param entity The entity
     * @return The query
     */
    @Override
    public String buildDeleteByIdQuery(PersistentEntity entity) {
        return MATCH_OPEN + ROOT + labelExpression(entity) + CLOSE_WHERE
            + identityExpression(entity.getIdentity(), ROOT) + " = $" + ID_PARAMETER + DETACH_DELETE + ROOT + RETURN_COUNT;
    }

    /**
     * Builds {@code OPTIONAL MATCH} on the identifier, counting the existing nodes, followed by {@code CREATE} only when
     * there are none: the query returns no rows when a node with the identifier exists. A uniqueness constraint on
     * the identifier, see {@link GraphIndex}, also rejects a concurrent insert of the same identifier.
     */
    @Override
    public String buildInsertNodeQuery(PersistentEntity entity, List<String> propertyNames) {
        PersistentProperty identity = entity.hasIdentity() ? entity.getIdentity() : null;
        if (identity == null || GraphEntities.isNativeId(identity)) {
            return buildWriteNodeQuery(entity, propertyNames, false);
        }
        String labels = labelExpression(entity);
        StringBuilder query = new StringBuilder("OPTIONAL MATCH (").append(EXISTING).append(labels).append(CLOSE_WHERE)
            .append(identityExpression(identity, EXISTING)).append(" = $").append(ID_PARAMETER)
            .append(WITH).append(COUNT_OPEN).append(EXISTING).append(") AS found WHERE found = 0")
            .append(" CREATE (").append(ROOT).append(labels).append(" {")
            .append(GraphEntities.escapeName(GraphEntities.propertyName(identity))).append(": $").append(ID_PARAMETER).append("})");
        appendSetProperties(query, ROOT, propertyNames);
        return query.append(RETURN).append(identityExpression(identity, ROOT)).append(" AS ").append(ID_PARAMETER).toString();
    }

    @Override
    public String buildUpdateVersionedNodeQuery(PersistentEntity entity, List<String> propertyNames) {
        PersistentProperty identity = entity.getIdentity();
        StringBuilder query = new StringBuilder(versionedMatch(entity));
        appendSetProperties(query, ROOT, propertyNames);
        return query.append(RETURN).append(identityExpression(identity, ROOT)).append(" AS ").append(ID_PARAMETER).toString();
    }

    @Override
    public String buildDeleteVersionedNodeQuery(PersistentEntity entity) {
        return versionedMatch(entity) + DETACH_DELETE + ROOT + RETURN_COUNT;
    }

    /**
     * Builds {@code CREATE CONSTRAINT ... IS UNIQUE} for unique indexes and {@code CREATE INDEX} for the others,
     * each with {@code IF NOT EXISTS}.
     *
     * @param entity The entity
     * @return The statements
     */
    @Override
    public List<String> buildCreateIndexStatements(PersistentEntity entity) {
        List<String> statements = new ArrayList<>();
        for (GraphIndex index : GraphIndex.of(entity)) {
            StringBuilder properties = new StringBuilder();
            for (String property : index.properties()) {
                if (!properties.isEmpty()) {
                    properties.append(", ");
                }
                properties.append(ROOT).append('.').append(GraphEntities.escapeName(property));
            }
            String target = GraphEntities.escapeName(index.name()) + " IF NOT EXISTS FOR (" + ROOT + ":" + GraphEntities.escapeName(index.label()) + ")";
            if (index.unique()) {
                String required = index.properties().size() == 1 ? properties.toString() : "(" + properties + ")";
                statements.add("CREATE CONSTRAINT " + target + " REQUIRE " + required + " IS UNIQUE");
            } else {
                statements.add("CREATE INDEX " + target + " ON (" + properties + ")");
            }
        }
        return statements;
    }

    @Override
    public boolean supportsBatchNodeWrites() {
        return true;
    }

    /**
     * Builds an {@code UNWIND} over the rows that creates, matches or merges each node like
     * {@link #buildWriteNodeQuery(PersistentEntity, List, boolean)} and sets its properties from the map of the row.
     * A versioned write locks the nodes like {@link #buildUpdateVersionedNodeQuery(PersistentEntity, List)}, then
     * collects them and writes them only when every row still has its version, so that it writes all nodes or none.
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties every node of the batch writes
     * @param idPresent     Whether the nodes have identifiers
     * @param versioned     Whether the nodes are only updated while they still have the version they were read with
     * @return The query
     */
    @Override
    public String buildWriteNodesQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent, boolean versioned) {
        PersistentProperty identity = entity.hasIdentity() ? entity.getIdentity() : null;
        StringBuilder query = new StringBuilder(UNWIND_ROWS);
        appendNodesClause(query, entity, identity, idPresent, versioned);
        return appendSetRowProperties(query, identity, propertyNames);
    }

    /**
     * Builds {@code OPTIONAL MATCH} on the identifiers of all rows, counting the existing nodes, followed by an
     * {@code UNWIND} that creates the nodes only when there are none, like
     * {@link #buildInsertNodeQuery(PersistentEntity, List)}: the query writes all nodes or none.
     */
    @Override
    public String buildInsertNodesQuery(PersistentEntity entity, List<String> propertyNames) {
        PersistentProperty identity = entity.hasIdentity() ? entity.getIdentity() : null;
        if (identity == null || GraphEntities.isNativeId(identity)) {
            return buildWriteNodesQuery(entity, propertyNames, false, false);
        }
        String labels = labelExpression(entity);
        StringBuilder query = new StringBuilder("OPTIONAL MATCH (").append(EXISTING).append(labels).append(CLOSE_WHERE)
            .append(identityExpression(identity, EXISTING)).append(" IN [").append(ROW).append(" IN $").append(ROWS_PARAMETER)
            .append(" | ").append(ROW).append('.').append(ID_PARAMETER).append(']')
            .append(WITH).append(COUNT_OPEN).append(EXISTING).append(") AS found WHERE found = 0 ").append(UNWIND_ROWS)
            .append(CREATE_OPEN).append(ROOT).append(labels).append(" {")
            .append(GraphEntities.escapeName(GraphEntities.propertyName(identity))).append(": ").append(ROW).append('.').append(ID_PARAMETER).append("})");
        return appendSetRowProperties(query, identity, propertyNames);
    }

    private String appendSetRowProperties(StringBuilder query, @Nullable PersistentProperty identity, List<String> propertyNames) {
        String idColumn = identity == null ? "null" : identityExpression(identity, ROOT);
        appendBatchProperties(query, ROW, propertyNames);
        return query.append(RETURN).append(ROW).append('.').append(ROW_POSITION).append(" AS ").append(ROW_POSITION).append(", ")
            .append(idColumn).append(" AS ").append(ID_PARAMETER).toString();
    }

    /**
     * Appends the clause that creates, matches or merges the node of each row.
     */
    private void appendNodesClause(StringBuilder query, PersistentEntity entity, @Nullable PersistentProperty identity,
                                   boolean idPresent, boolean versioned) {
        String labels = labelExpression(entity);
        String row = ROW;
        if (identity == null || (GraphEntities.isNativeId(identity) && !idPresent)) {
            query.append(CREATE_OPEN).append(ROOT).append(labels).append(')');
        } else if (GraphEntities.isNativeId(identity) || versioned) {
            query.append(MATCH_OPEN).append(ROOT).append(labels).append(CLOSE_WHERE)
                .append(identityExpression(identity, ROOT)).append(" = ").append(row).append('.').append(ID_PARAMETER);
            if (versioned) {
                PersistentProperty version = entity.hasVersion() ? entity.getVersion() : null;
                if (version == null) {
                    throw new IllegalArgumentException("Entity [" + entity.getName() + "] has no @Version property");
                }
                String matched = "matched";
                query.append(SET).append(ROOT).append('.').append(LOCK_PROPERTY).append(" = true REMOVE ").append(ROOT).append('.').append(LOCK_PROPERTY)
                    .append(WITH).append("collect(CASE WHEN ").append(ROOT).append('.').append(GraphEntities.escapeName(GraphEntities.propertyName(version)))
                    .append(" = ").append(row).append('.').append(VERSION_PARAMETER)
                    .append(" THEN {node: ").append(ROOT).append(", row: ").append(row).append("} END) AS ").append(matched)
                    .append(" WHERE size(").append(matched).append(") = size($").append(ROWS_PARAMETER).append(')')
                    .append(" UNWIND ").append(matched).append(" AS current")
                    .append(" WITH current.node AS ").append(ROOT).append(", current.row AS ").append(row);
            }
        } else {
            query.append("MERGE (").append(ROOT).append(labels).append(" {")
                .append(GraphEntities.escapeName(GraphEntities.propertyName(identity))).append(": ").append(row).append('.').append(ID_PARAMETER).append("})");
        }
    }

    /**
     * Appends the {@code SET} of the properties of the nodes of a batched write from the map of each row.
     *
     * @param query         The query
     * @param row           The variable of the row
     * @param propertyNames The stored names of the properties every node of the batch writes
     */
    protected void appendBatchProperties(StringBuilder query, String row, List<String> propertyNames) {
        appendBatchProperties(query, ROOT, row, propertyNames);
    }

    /**
     * Appends the {@code SET} of the properties of a graph element of a batched write from the map of its row.
     *
     * @param query         The query
     * @param variable      The variable of the graph element
     * @param row           The variable of the row
     * @param propertyNames The stored names of the properties every row of the batch writes
     * @since 5.3.0
     */
    protected void appendBatchProperties(StringBuilder query, String variable, String row, List<String> propertyNames) {
        query.append(SET).append(variable).append(" += ").append(row).append('.').append(ROW_PROPERTIES);
    }

    @Override
    public boolean supportsBatchedLinks() {
        return true;
    }

    /**
     * Builds an {@code UNWIND} over the rows that matches the owner and the target of each row and merges the
     * relationship between them like {@link #buildLinkQuery(Association, PersistentEntity, PersistentEntity, List, PersistentProperty)}.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties every row writes
     * @param relationshipIdentity The identity of the relationship entity, or null if none
     * @return The query
     */
    @Override
    public String buildLinksQuery(Association association,
                                  PersistentEntity owner,
                                  PersistentEntity target,
                                  List<String> propertyNames,
                                  @Nullable PersistentProperty relationshipIdentity) {
        String row = "row";
        StringBuilder query = new StringBuilder("UNWIND $").append(ROWS_PARAMETER).append(" AS ").append(row).append(' ');
        appendLinkNodes(query, owner, target, row);
        query.append(" MERGE ");
        String rel = "[" + PATH_RELATIONSHIP + ":" + GraphEntities.escapeName(GraphEntities.relationshipType(association)) + "]";
        query.append(directed("(" + LINK_FROM + ")", rel, "(" + LINK_TO + ")", GraphEntities.direction(association)));
        if (!propertyNames.isEmpty()) {
            appendBatchProperties(query, PATH_RELATIONSHIP, row, propertyNames);
        }
        return query.append(RETURN).append(row).append('.').append(ROW_POSITION).append(" AS ").append(ROW_POSITION).append(", ")
            .append(relationshipIdentity != null ? identityExpression(relationshipIdentity, PATH_RELATIONSHIP) : "null")
            .append(" AS ").append(ID_PARAMETER).toString();
    }

    /**
     * Appends the {@code MATCH} of the owner and the target of a row of a batched link write, as {@code a} and {@code b}.
     *
     * @param query  The query
     * @param owner  The entity that declares the association
     * @param target The node entity at the far end
     * @param row    The variable of the row
     * @since 5.3.0
     */
    protected void appendLinkNodes(StringBuilder query, PersistentEntity owner, PersistentEntity target, String row) {
        query.append(MATCH_OPEN)
            .append(LINK_FROM).append(labelExpression(owner)).append("), (")
            .append(LINK_TO).append(labelExpression(target)).append(CLOSE_WHERE)
            .append(identityExpression(owner.getIdentity(), LINK_FROM)).append(" = ").append(row).append('.').append(LINK_FROM_PARAMETER)
            .append(AND)
            .append(identityExpression(target.getIdentity(), LINK_TO)).append(" = ").append(row).append('.').append(LINK_TO_PARAMETER);
    }

    /**
     * Matches the node of a versioned write. Setting and removing a lock property takes the write lock of the node,
     * without leaving a property behind, before the version is compared: a write that committed while the lock was
     * awaited is seen rather than overwritten. Neither setting the version to itself, whose value is read before the
     * lock is taken, nor removing a property the node does not have, which Neo4j skips, takes the lock in time.
     */
    private String versionedMatch(PersistentEntity entity) {
        PersistentProperty identity = entity.getIdentity();
        PersistentProperty version = entity.hasVersion() ? entity.getVersion() : null;
        if (identity == null || version == null) {
            throw new IllegalArgumentException("Entity [" + entity.getName() + "] needs an identity and a @Version property for versioned writes");
        }
        String versionProperty = ROOT + "." + GraphEntities.escapeName(GraphEntities.propertyName(version));
        return MATCH_OPEN + ROOT + labelExpression(entity) + CLOSE_WHERE
            + identityExpression(identity, ROOT) + " = $" + ID_PARAMETER
            + SET + ROOT + "." + LOCK_PROPERTY + " = true REMOVE " + ROOT + "." + LOCK_PROPERTY
            + WITH + ROOT + WHERE + versionProperty + " = $" + VERSION_PARAMETER;
    }

    /**
     * Builds the query that links two nodes with the relationship of an association. The identifiers of the owner and
     * the target are bound to {@code $from} and {@code $to}. For a relationship entity the properties are bound to
     * {@code $v0}, {@code $v1} and so on, and the query returns the identifier of the relationship as {@code id}.
     *
     * @param association   The association
     * @param owner         The entity that declares the association
     * @param target        The node entity at the far end
     * @param propertyNames The stored names of the relationship properties to write
     * @param relationshipIdentity The identity of the relationship entity, or null if none
     * @return The query
     */
    @Override
    public String buildLinkQuery(Association association,
                                 PersistentEntity owner,
                                 PersistentEntity target,
                                 List<String> propertyNames,
                                 @Nullable PersistentProperty relationshipIdentity) {
        StringBuilder query = linkEndpoints(owner, target).append(" MERGE ")
            .append(directed("(" + LINK_FROM + ")", linkRelationship(association), "(" + LINK_TO + ")", GraphEntities.direction(association)));
        return appendLinkResult(query, propertyNames, relationshipIdentity);
    }

    /**
     * Builds the query that creates a new relationship entity between two nodes, which may already be connected by
     * another one. The parameters are those of {@link #buildLinkQuery(Association, PersistentEntity, PersistentEntity, List, PersistentProperty)}.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties to write
     * @param relationshipIdentity The identity of the relationship entity
     * @return The query
     */
    @Override
    public String buildCreateLinkQuery(Association association,
                                       PersistentEntity owner,
                                       PersistentEntity target,
                                       List<String> propertyNames,
                                       PersistentProperty relationshipIdentity) {
        // Unlike MERGE, CREATE needs a direction
        Direction direction = GraphEntities.direction(association);
        StringBuilder query = linkEndpoints(owner, target).append(" CREATE ")
            .append(directed("(" + LINK_FROM + ")", linkRelationship(association), "(" + LINK_TO + ")", direction == Direction.UNDIRECTED ? Direction.OUTGOING : direction));
        return appendLinkResult(query, propertyNames, relationshipIdentity);
    }

    /**
     * Builds the query that updates a saved relationship entity, matched by its identifier in the parameter
     * {@code $id}. It returns no row if the relationship no longer connects the two nodes.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties to write
     * @param relationshipIdentity The identity of the relationship entity
     * @return The query
     */
    @Override
    public String buildUpdateLinkQuery(Association association,
                                       PersistentEntity owner,
                                       PersistentEntity target,
                                       List<String> propertyNames,
                                       PersistentProperty relationshipIdentity) {
        StringBuilder query = linkPattern(association, owner, target, " = $")
            .append(AND)
            .append(identityExpression(relationshipIdentity, PATH_RELATIONSHIP)).append(" = $").append(ID_PARAMETER);
        return appendLinkResult(query, propertyNames, relationshipIdentity);
    }

    /**
     * Builds the query that removes the relationships of a single-valued association to any node but the given one.
     *
     * @param association The association
     * @param owner       The entity that declares the association
     * @param target      The node entity at the far end
     * @return The query
     */
    @Override
    public String buildUnlinkOthersQuery(Association association, PersistentEntity owner, PersistentEntity target) {
        return linkPattern(association, owner, target, NOT_EQUAL_PARAMETER)
            + " DELETE " + PATH_RELATIONSHIP + RETURN_COUNT;
    }

    /**
     * Builds the query that removes the relationships of a single-valued association to relationship entities, except
     * the one to the node in {@code $to} with the identifier in {@code $id}. Without an identity the query binds only
     * {@code $from} and removes them all.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param relationshipIdentity The identity of the relationship to keep, or null to keep none
     * @return The query
     * @since 5.3.0
     */
    @Override
    public String buildUnlinkOtherRelationshipsQuery(Association association,
                                                     PersistentEntity owner,
                                                     PersistentEntity target,
                                                     @Nullable PersistentProperty relationshipIdentity) {
        StringBuilder query = linkFrom(association, owner, target);
        if (relationshipIdentity != null) {
            query.append(" AND (")
                .append(identityExpression(target.getIdentity(), LINK_TO)).append(NOT_EQUAL_PARAMETER).append(LINK_TO_PARAMETER)
                .append(" OR ")
                .append(identityExpression(relationshipIdentity, PATH_RELATIONSHIP)).append(NOT_EQUAL_PARAMETER).append(ID_PARAMETER);
            if (!GraphEntities.isNativeId(relationshipIdentity)) {
                // A relationship that was not written by the mapping may have no identifier, which is not equal to anything
                query.append(" OR ").append(identityExpression(relationshipIdentity, PATH_RELATIONSHIP)).append(" IS NULL");
            }
            query.append(')');
        }
        return query.append(" DELETE ").append(PATH_RELATIONSHIP).append(RETURN_COUNT).toString();
    }

    /**
     * Renders the expression that sorts by the identifier of the root node, which a database-assigned identifier
     * does not hold as a property.
     *
     * @param identity The identity property
     * @return The expression
     */
    @Override
    public String rootIdentityExpression(PersistentProperty identity) {
        return identityExpression(identity, ROOT);
    }

    private StringBuilder linkEndpoints(PersistentEntity owner, PersistentEntity target) {
        return new StringBuilder(MATCH_OPEN)
            .append(LINK_FROM).append(labelExpression(owner)).append("), (")
            .append(LINK_TO).append(labelExpression(target)).append(CLOSE_WHERE)
            .append(identityExpression(owner.getIdentity(), LINK_FROM)).append(" = $").append(LINK_FROM_PARAMETER)
            .append(AND)
            .append(identityExpression(target.getIdentity(), LINK_TO)).append(" = $").append(LINK_TO_PARAMETER);
    }

    private StringBuilder linkPattern(Association association, PersistentEntity owner, PersistentEntity target, String targetComparison) {
        return linkFrom(association, owner, target)
            .append(AND)
            .append(identityExpression(target.getIdentity(), LINK_TO)).append(targetComparison).append(LINK_TO_PARAMETER);
    }

    private StringBuilder linkFrom(Association association, PersistentEntity owner, PersistentEntity target) {
        String relationship = directed("(" + LINK_FROM + labelExpression(owner) + ")", linkRelationship(association),
            "(" + LINK_TO + labelExpression(target) + ")", GraphEntities.direction(association));
        return new StringBuilder("MATCH ").append(relationship).append(WHERE)
            .append(identityExpression(owner.getIdentity(), LINK_FROM)).append(" = $").append(LINK_FROM_PARAMETER);
    }

    private static String linkRelationship(Association association) {
        return "[" + PATH_RELATIONSHIP + ":" + GraphEntities.escapeName(GraphEntities.relationshipType(association)) + "]";
    }

    private String appendLinkResult(StringBuilder query, List<String> propertyNames, @Nullable PersistentProperty relationshipIdentity) {
        appendSetProperties(query, PATH_RELATIONSHIP, propertyNames);
        query.append(RETURN);
        if (relationshipIdentity != null) {
            query.append(identityExpression(relationshipIdentity, PATH_RELATIONSHIP));
        } else {
            query.append("null");
        }
        return query.append(" AS ").append(ID_PARAMETER).toString();
    }

    /**
     * Appends a {@code SET} clause that writes the given properties from the parameters {@code $v0}, {@code $v1} and so on.
     *
     * @param query         The query
     * @param variable      The variable of the graph element
     * @param propertyNames The stored property names
     */
    protected void appendSetProperties(StringBuilder query, String variable, List<String> propertyNames) {
        if (propertyNames.isEmpty()) {
            return;
        }
        query.append(SET);
        for (int i = 0; i < propertyNames.size(); i++) {
            if (i > 0) {
                query.append(", ");
            }
            query.append(variable).append('.').append(GraphEntities.escapeName(propertyNames.get(i)))
                .append(" = $").append(VALUE_PARAMETER_PREFIX).append(i);
        }
    }

    /**
     * Builds a query for paths or relationships between nodes.
     *
     * @param definition The definition
     * @return The query
     */
    @Override
    public QueryResult buildPathQuery(PathQueryDefinition definition) {
        PersistentEntity entity = definition.entity();
        PersistentEntity endEntity = definition.endNodeEntity();
        if (definition.start() != null && definition.endpointProperty() == null && !entity.hasIdentity()) {
            throw new IllegalArgumentException("Entity [" + entity.getName() + "] has no identity to match path endpoints by");
        }
        if (definition.end() != null && definition.endEndpointMatchProperty() == null) {
            throw new IllegalArgumentException("Entity [" + endEntity.getName() + "] has no identity to match path endpoints by");
        }
        QueryState state = new QueryState(entity, List.of());
        String label = labelExpression(entity);
        String endLabel = labelExpression(endEntity);
        List<String> conditions = new ArrayList<>();
        if (definition.start() != null) {
            conditions.add(endpointCondition(state, definition.endpointMatchProperty(), definition.endpointProperty() == null, PATH_START, definition.start()));
        }
        if (definition.end() != null) {
            conditions.add(endpointCondition(state, definition.endEndpointMatchProperty(), definition.endMatchedByIdentity(), PATH_END, definition.end()));
        }
        String types = CypherFragments.relationshipTypes(definition.relationships());
        StringBuilder query = new StringBuilder("MATCH ");
        if (definition.kind() == PathQueryDefinition.Kind.RELATIONSHIPS) {
            appendRelationshipQuery(query, definition, label, endLabel, types, conditions);
        } else {
            appendPathQuery(query, definition, label, endLabel, types, conditions);
        }
        return QueryResult.of(query.toString(), List.of(query.toString()), state.parameterBindings, state.additionalRequiredParameters);
    }

    private void appendRelationshipQuery(StringBuilder query, PathQueryDefinition definition, String label, String endLabel, String types, List<String> conditions) {
        Direction direction = definition.direction();
        if (direction == Direction.UNDIRECTED && (definition.start() == null || definition.end() == null) && !definition.hasDifferentEndEntity()) {
            // Without both endpoints an undirected pattern between nodes of one entity returns each relationship twice;
            // the runtime does the same for a bound direction
            direction = Direction.OUTGOING;
        }
        String onceCondition = definition.matchesEitherDirection() ? onceCondition(label, endLabel) : null;
        if (onceCondition != null) {
            conditions.add(definition.whenUndirected(onceCondition));
        }
        query.append(pathPattern(definition, direction, "(" + PATH_START + label + ")", "[" + PATH_RELATIONSHIP + types + "]", "(" + PATH_END + endLabel + ")"));
        CypherFragments.appendWhere(query, conditions);
        switch (definition.result()) {
            case COUNT -> query.append(" RETURN count(").append(PATH_RELATIONSHIP).append(CLOSE_AS_RESULT);
            case EXISTS -> query.append(" RETURN true AS result LIMIT 1");
            default -> {
                query.append(RETURN).append(PATH_RELATIONSHIP).append(", ");
                if (definition.relationshipEntity()) {
                    // The relationship entity reads its target node from the far end of the pattern
                    query.append(PATH_START).append(" AS ").append(RELATIONSHIP_FROM).append(", ").append(PATH_END).append(" AS ").append(RELATIONSHIP_TO);
                } else {
                    query.append("startNode(").append(PATH_RELATIONSHIP).append(CLOSE_AS).append(RELATIONSHIP_FROM)
                        .append(", endNode(").append(PATH_RELATIONSHIP).append(CLOSE_AS).append(RELATIONSHIP_TO);
                }
            }
        }
    }

    /**
     * The condition that keeps an undirected relationship pattern from matching a relationship both ways round, which
     * it does when the nodes at its ends carry the labels of either end. The match in the stored direction is kept.
     *
     * @param startLabel The label expression of the start node
     * @param endLabel   The label expression of the end node
     * @return The condition, or null if no node carries the labels of both ends
     */
    protected @Nullable String onceCondition(String startLabel, String endLabel) {
        return "(startNode(" + PATH_RELATIONSHIP + ") = " + PATH_START + " OR NOT (" + PATH_START + endLabel + AND + PATH_END + startLabel + "))";
    }

    private void appendPathQuery(StringBuilder query, PathQueryDefinition definition, String label, String endLabel, String types, List<String> conditions) {
        if (definition.kind() != PathQueryDefinition.Kind.ALL) {
            // shortestPath fails on the same node at both ends, which an unconstrained endpoint, or nodes of different
            // entities that share a label, can match
            conditions.add(PATH_START + " <> " + PATH_END);
        }
        query.append('(').append(PATH_START).append(label).append("), (").append(PATH_END).append(endLabel).append(')');
        CypherFragments.appendWhere(query, conditions);
        appendPathMatch(query, definition, "[" + types + pathDepth(definition) + "]");
        appendPathReturn(query, definition);
    }

    /**
     * Renders the pattern of a path query, leaving the direction to the runtime when it is a method argument.
     *
     * @param definition   The definition
     * @param direction    The direction to render when it is not bound
     * @param from         The pattern of the start node
     * @param relationship The relationship pattern
     * @param to           The pattern of the end node
     * @return The pattern
     */
    protected static String pathPattern(PathQueryDefinition definition, Direction direction, String from, String relationship, String to) {
        if (definition.directionBound()) {
            return from + PathQueryDefinition.PATH_LEFT_TOKEN + relationship + PathQueryDefinition.PATH_RIGHT_TOKEN + to;
        }
        return directed(from, relationship, to, direction);
    }

    /**
     * The flags of a case-insensitive {@code LIKE}, which is matched as a regular expression.
     *
     * @return The embedded flags
     */
    protected String caseInsensitiveLikeFlags() {
        // u: a Java regular expression otherwise folds the case of ASCII only
        return "(?siu)";
    }

    /**
     * Translates a {@code LIKE} pattern into the regular expression the database matches with {@code =~}.
     *
     * @param pattern The pattern
     * @param escape  The escape character
     * @return The regular expression
     */
    protected String likeRegex(String pattern, char escape) {
        return LikePatternConverter.toRegex(pattern, escape);
    }

    /**
     * The converter that translates a {@code LIKE} pattern bound as a method argument, as {@link #likeRegex} does.
     *
     * @return The converter class name
     */
    protected String likePatternConverter() {
        return LikePatternConverter.class.getName();
    }

    /**
     * Whether the database can search paths of any length.
     *
     * @return True if path queries may omit a maximum depth
     */
    protected boolean supportsUnboundedPaths() {
        return true;
    }

    /**
     * Appends the {@code RETURN} clause of a path query.
     *
     * @param query      The query
     * @param definition The definition
     */
    protected void appendPathReturn(StringBuilder query, PathQueryDefinition definition) {
        switch (definition.result()) {
            case COUNT -> query.append(" RETURN count(").append(PATH).append(CLOSE_AS_RESULT);
            case EXISTS -> query.append(" RETURN true AS result LIMIT 1");
            default -> {
                query.append(RETURN).append(PATH);
                if (definition.kind() == PathQueryDefinition.Kind.ALL) {
                    query.append(" ORDER BY length(").append(PATH).append(')');
                }
            }
        }
    }

    private String pathDepth(PathQueryDefinition definition) {
        if (definition.maxDepthBound()) {
            return "*1.." + PathQueryDefinition.PATH_LIMIT_TOKEN;
        }
        if (definition.maxDepth() > 0) {
            return "*1.." + definition.maxDepth();
        }
        if (supportsUnboundedPaths()) {
            // A path without a limit is bounded by micronaut.data.graph.max-path-depth at runtime,
            // as a variable-length path visits every path up to its depth
            return "*1.." + PathQueryDefinition.MAX_PATH_DEPTH_TOKEN;
        }
        throw new IllegalArgumentException("This database needs a maximum depth for path queries: add an int parameter annotated with @PathLimit, or annotate the method with @PathLimit(n)");
    }

    /**
     * Renders the label expression of a node pattern, for example {@code :Person:Actor}.
     *
     * @param entity The entity
     * @return The label expression
     */
    protected String labelExpression(PersistentEntity entity) {
        return GraphEntities.labelExpression(entity);
    }

    /**
     * Appends the clause that matches the paths, binding them to the variable {@code p}.
     *
     * @param query        The query
     * @param definition   The definition
     * @param relationship The variable-length relationship pattern, for example {@code [:KNOWS*1..5]}
     */
    protected void appendPathMatch(StringBuilder query, PathQueryDefinition definition, String relationship) {
        appendPathMatch(query, definition.kind(), pathPattern(definition, definition.direction(), "(" + PATH_START + ")", relationship, "(" + PATH_END + ")"));
    }

    private static void appendPathMatch(StringBuilder query, PathQueryDefinition.Kind kind, String pattern) {
        query.append(INNER_MATCH).append(PATH).append(" = ");
        switch (kind) {
            case SHORTEST -> query.append("shortestPath(").append(pattern).append(')');
            case ALL_SHORTEST -> query.append("allShortestPaths(").append(pattern).append(')');
            default -> query.append(pattern);
        }
    }

    private String endpointCondition(QueryState state, PersistentProperty property, boolean identity, String variable, BindingParameter parameter) {
        io.micronaut.data.model.PersistentPropertyPath path = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), property);
        int index = state.pushParameter(parameter, BindingParameter.BindingContext.create()
            .incomingMethodParameterProperty(path)
            .outgoingQueryParameterProperty(path));
        String expression = identity
            ? identityExpression(property, variable)
            : variable + "." + GraphEntities.escapeName(GraphEntities.propertyName(property));
        return expression + " = " + parameterPlaceholder(index);
    }

    /**
     * Renders a relationship pattern between two node patterns in the given direction.
     *
     * @param from         The pattern of the start node
     * @param relationship The relationship pattern
     * @param to           The pattern of the end node
     * @param direction    The direction
     * @return The pattern
     */
    protected static String directed(String from, String relationship, String to, Direction direction) {
        return switch (direction) {
            case OUTGOING -> from + "-" + relationship + "->" + to;
            case INCOMING -> from + "<-" + relationship + "-" + to;
            case UNDIRECTED -> from + "-" + relationship + "-" + to;
        };
    }

    @Override
    public String buildLimitAndOffset(long limit, long offset) {
        StringBuilder sb = new StringBuilder();
        if (offset > 0) {
            sb.append(" SKIP ").append(offset);
        }
        if (limit > 0) {
            sb.append(" LIMIT ").append(limit);
        }
        return sb.toString();
    }

    /**
     * Renders the expression that reads the identifier of a graph element.
     *
     * @param identity The identity property
     * @param variable The variable of the graph element
     * @return The expression
     */
    protected String identityExpression(PersistentProperty identity, String variable) {
        if (GraphEntities.isNativeId(identity)) {
            String typeName = identity.getTypeName();
            if (typeName.equals(String.class.getName())) {
                return "elementId(" + variable + ")";
            }
            return "id(" + variable + ")";
        }
        return variable + "." + GraphEntities.escapeName(GraphEntities.propertyName(identity));
    }

    /**
     * Renders a parameter placeholder.
     *
     * @param index The parameter index
     * @return The placeholder
     */
    protected String parameterPlaceholder(int index) {
        return "$" + PARAMETER_PREFIX + index;
    }

    /**
     * Renders the predicate that a pattern starting at the root node exists. A plain pattern is a
     * predicate on its own; a pattern that needs a condition on one of its nodes becomes an
     * {@code EXISTS} subquery.
     *
     * @param pattern The pattern
     * @param where   The condition on the nodes of the pattern, or null
     * @return The predicate
     */
    protected String existsPattern(String pattern, @Nullable String where) {
        return where == null ? pattern : "EXISTS { MATCH " + pattern + WHERE + where + " }";
    }

    /**
     * Renders the expression that collects the fetched values of a relationship entity association.
     *
     * @param relVariable  The variable of the relationship
     * @param nodeVariable The variable of the target node
     * @return The expression
     */
    protected String relationshipEntityCollectExpression(String relVariable, String nodeVariable) {
        return "collect(CASE WHEN " + relVariable + " IS NULL THEN NULL ELSE {" + REL_KEY + ": " + relVariable + ", " + NODE_KEY + ": " + nodeVariable + "} END)";
    }

    private void appendMatch(StringBuilder query, QueryState state, @Nullable String where) {
        query.append(MATCH_OPEN).append(ROOT).append(labelExpression(state.entity)).append(')');
        List<Pattern> patterns = List.copyOf(state.patterns.values());
        int required = Math.min(state.requiredPatterns, patterns.size());
        for (Pattern pattern : patterns.subList(0, required)) {
            query.append(", ").append(pattern.text);
        }
        if (where != null && !where.isEmpty()) {
            query.append(WHERE).append(where);
        }
        for (Pattern pattern : patterns.subList(required, patterns.size())) {
            query.append(OPTIONAL_MATCH).append(pattern.text);
        }
    }

    /**
     * Appends the clause that collects the relationships of types the entity does not declare into the column
     * {@link #DYNAMIC_RELATIONSHIPS_COLUMN}, when the entity has a
     * {@link io.micronaut.data.graph.annotation.DynamicRelationships} property.
     *
     * @param query   The query, positioned after the matches of the root node
     * @param entity  The entity
     * @param columns The columns already carried with the root node; the new column is added
     * @param carried Further values carried with the root node, such as aggregated order keys
     */
    protected void appendDynamicRelationships(StringBuilder query, PersistentEntity entity, List<String> columns, List<String> carried) {
        if (GraphEntities.findDynamicRelationships(entity) == null) {
            return;
        }
        query.append(" OPTIONAL MATCH (").append(ROOT).append(")-[dr]->(dn)");
        List<String> declared = GraphEntities.outgoingRelationshipTypes(entity);
        if (!declared.isEmpty()) {
            query.append(" WHERE NOT type(dr) IN ").append(asLiteral(declared));
        }
        query.append(WITH).append(ROOT);
        for (String alias : carried) {
            query.append(", ").append(alias);
        }
        for (String column : columns) {
            query.append(", ").append(column);
        }
        query.append(", collect(CASE WHEN dr IS NULL THEN NULL ELSE {").append(DYNAMIC_TYPE_KEY).append(": type(dr), ")
            .append(NODE_KEY).append(": dn} END) AS ").append(DYNAMIC_RELATIONSHIPS_COLUMN);
        columns.add(DYNAMIC_RELATIONSHIPS_COLUMN);
    }

    private List<String> appendFetchJoins(StringBuilder query, QueryState state, List<String> carried) {
        List<String> columns = new ArrayList<>();
        // Trees are keyed by relationship name at every level, so joins such as directors.mentor and
        // directors.awards share one tree for directors
        Map<String, JoinTree> nested = new LinkedHashMap<>();
        List<JoinPath> direct = new ArrayList<>();
        for (JoinPath joinPath : state.joinPaths) {
            if (!joinPath.getJoinType().isFetch()) {
                continue;
            }
            Association[] associationPath = joinPath.getAssociationPath();
            boolean relationshipEntity = GraphEntities.isRelationshipEntity(associationPath[0].getAssociatedEntity());
            if (associationPath.length > 1 && !relationshipEntity) {
                // A path through node relationships, such as directors.mentor, is fetched as a tree
                Association first = associationPath[0];
                JoinTree tree = nested.computeIfAbsent(first.getName(), name -> new JoinTree(first));
                // An inner join cannot match below an absent relationship, so the whole path is inner
                boolean inner = joinPath.getJoinType() == Join.Type.INNER_FETCH;
                tree.inner |= inner;
                for (int i = 1; i < associationPath.length; i++) {
                    tree = tree.child(associationPath[i]);
                    tree.inner |= inner;
                }
            } else {
                direct.add(joinPath);
            }
        }
        for (JoinPath joinPath : direct) {
            // A relationship fetched as a tree already includes its nodes
            Association[] associationPath = joinPath.getAssociationPath();
            if (associationPath.length > 1 || !nested.containsKey(associationPath[0].getName())) {
                appendFetchJoin(query, joinPath, columns, carried);
            } else if (joinPath.getJoinType() == Join.Type.INNER_FETCH) {
                nested.get(associationPath[0].getName()).inner = true;
            }
        }
        nested.values().forEach(tree -> appendNestedFetchJoin(query, tree, columns, carried));
        return columns;
    }

    /**
     * Fetches a relationship and the relationships of its nodes: each node of the relationship is collected as a map
     * holding the node under {@code node} and the collected nodes of each nested relationship under its name.
     */
    private void appendNestedFetchJoin(StringBuilder query, JoinTree tree, List<String> columns, List<String> carried) {
        String column = JOIN_COLUMN_PREFIX + tree.association.getName();
        if (columns.contains(column)) {
            return;
        }
        List<String> scope = new ArrayList<>();
        scope.add(ROOT);
        scope.addAll(carried);
        scope.addAll(columns);
        String collect = appendJoinTree(query, ROOT, tree, scope, "j" + columns.size());
        query.append(WITH).append(String.join(", ", scope)).append(", ").append(collect).append(" AS ").append(column);
        columns.add(column);
    }

    private String appendJoinTree(StringBuilder query, String from, JoinTree tree, List<String> carried, String variable) {
        Association association = tree.association;
        if (!GraphEntities.isRelationship(association)) {
            throw new IllegalArgumentException("Association [" + association.getName() + "] is not a @Relationship and cannot be joined");
        }
        if (GraphEntities.isRelationshipEntity(association.getAssociatedEntity())) {
            throw new IllegalArgumentException("Graph repositories can only join relationships with properties at the start of a join path, found: " + association.getName());
        }
        PersistentEntity target = GraphEntities.targetNodeEntity(association);
        query.append(tree.inner ? INNER_MATCH : OPTIONAL_MATCH)
            .append(GraphEntities.relationshipPattern(association, from, null, "(" + variable + labelExpression(target) + ")"));
        // The collects are DISTINCT: a node reached through parallel relationships, or the rows a sibling branch
        // multiplied, would otherwise be collected more than once
        if (tree.children.isEmpty()) {
            return "collect(DISTINCT " + variable + ")";
        }
        List<String> scope = new ArrayList<>(carried);
        scope.add(variable);
        StringBuilder map = new StringBuilder("{").append(NODE_KEY).append(": ").append(variable).append(", ").append(NESTED_KEY).append(": {");
        int index = 0;
        for (JoinTree child : tree.children.values()) {
            String childColumn = variable + "_" + index++;
            String childCollect = appendJoinTree(query, variable, child, scope, childColumn + "n");
            query.append(WITH).append(String.join(", ", scope)).append(", ").append(childCollect).append(" AS ").append(childColumn);
            scope.add(childColumn);
            map.append(index == 1 ? "" : ", ").append(GraphEntities.escapeName(child.association.getName())).append(": ").append(childColumn);
        }
        return "collect(DISTINCT CASE WHEN " + variable + " IS NULL THEN NULL ELSE " + map.append("}}") + " END)";
    }

    private void appendFetchJoin(StringBuilder query, JoinPath joinPath, List<String> columns, List<String> carried) {
        Association[] associationPath = joinPath.getAssociationPath();
        Association association = associationPath[0];
        boolean relationshipEntity = GraphEntities.isRelationshipEntity(association.getAssociatedEntity());
        if (associationPath.length > 2 || (associationPath.length == 2 && !(relationshipEntity && CypherFragments.isTargetNode(associationPath[1])))) {
            throw new IllegalArgumentException("Graph repositories can only join a relationship with properties and its target node, found join path: " + joinPath.getPath());
        }
        if (!GraphEntities.isRelationship(association)) {
            throw new IllegalArgumentException("Association [" + association.getName() + "] is not a @Relationship and cannot be joined");
        }
        String column = JOIN_COLUMN_PREFIX + association.getName();
        if (!columns.contains(column)) {
            int index = columns.size();
            String nodeVariable = "j" + index;
            PersistentEntity target = GraphEntities.targetNodeEntity(association);
            String nodePattern = "(" + nodeVariable + labelExpression(target) + ")";
            query.append(joinPath.getJoinType() == Join.Type.INNER_FETCH ? INNER_MATCH : OPTIONAL_MATCH);
            String collect;
            if (relationshipEntity) {
                String relVariable = "r" + index;
                query.append(GraphEntities.relationshipPattern(association, ROOT, relVariable, nodePattern));
                collect = relationshipEntityCollectExpression(relVariable, nodeVariable);
            } else {
                query.append(GraphEntities.relationshipPattern(association, ROOT, null, nodePattern));
                collect = "collect(DISTINCT " + nodeVariable + ")";
            }
            query.append(WITH).append(ROOT);
            for (String alias : carried) {
                query.append(", ").append(alias);
            }
            for (String previous : columns) {
                query.append(", ").append(previous);
            }
            query.append(", ").append(collect).append(" AS ").append(column);
            columns.add(column);
        }
    }

    private @Nullable String renderWhere(@Nullable Predicate predicate, QueryState state) {
        if (predicate == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (predicate instanceof IPredicate iPredicate) {
            iPredicate.visitPredicate(new PredicateRenderer(state, sb));
        } else {
            throw new IllegalStateException("Unsupported predicate type: " + predicate.getClass().getName());
        }
        return sb.toString();
    }

    private List<OrderItem> renderOrders(List<Order> orders, QueryState state) {
        if (orders == null || orders.isEmpty()) {
            return List.of();
        }
        List<OrderItem> items = new ArrayList<>(orders.size());
        for (Order order : orders) {
            StringBuilder expression = new StringBuilder();
            ExpressionRenderer renderer = new ExpressionRenderer(state, expression);
            state.associationResolved = false;
            boolean ignoreCase = order instanceof DefaultOrder<?> defaultOrder && defaultOrder.isIgnoreCase();
            Nulls nulls = order instanceof DefaultOrder<?> defaultOrder ? defaultOrder.getNullPrecedence() : Nulls.NONE;
            if (ignoreCase) {
                expression.append(TO_LOWER);
                renderer.appendExpression(order.getExpression(), null);
                expression.append(')');
            } else {
                renderer.appendExpression(order.getExpression(), null);
            }
            items.add(new OrderItem(expression.toString(), order.isAscending(), nulls, state.associationResolved));
        }
        return items;
    }

    /**
     * Renders a literal value. Temporal values are rendered through the Cypher temporal functions, so that they
     * compare with the temporal properties the values are stored as.
     *
     * @param value The value
     * @return The Cypher literal
     */
    protected String asLiteral(@Nullable Object value) {
        return switch (value) {
            case null -> "null";
            case Number number -> number.toString();
            case Boolean bool -> bool.toString();
            case Enum<?> e -> CypherFragments.quote(e.name());
            case Collection<?> collection -> collection.stream().map(this::asLiteral).collect(Collectors.joining(", ", "[", "]"));
            case Temporal temporal -> CypherTemporals.literal(temporal);
            case TemporalAmount amount -> CypherTemporals.literal(amount);
            // Deliberately a string: Cypher has no UUID type, so UUID properties are stored and compared as strings
            case UUID uuid -> CypherFragments.quote(uuid.toString());
            default -> CypherFragments.quote(value.toString());
        };
    }

    /**
     * A relationship pattern added to the {@code MATCH} clause by a criterion on an association.
     *
     * @param text         The pattern
     * @param nodeVariable The variable of the target node
     * @param relVariable  The variable of the relationship, or null if it has none
     */
    private record Pattern(String text, String nodeVariable, @Nullable String relVariable) {
    }

    /**
     * The state of a query being built.
     */
    private final class QueryState {
        private final PersistentEntity entity;
        private final Collection<JoinPath> joinPaths;
        private final Map<String, Pattern> patterns = new LinkedHashMap<>();
        private final List<QueryParameterBinding> parameterBindings = new ArrayList<>();
        private final Map<String, String> additionalRequiredParameters = new LinkedHashMap<>();
        private int requiredPatterns = Integer.MAX_VALUE;
        private boolean associationResolved;
        private int position;
        private int relatedVariables;

        private QueryState(PersistentEntity entity, @Nullable Collection<JoinPath> joinPaths) {
            this.entity = entity;
            this.joinPaths = joinPaths == null ? List.of() : joinPaths;
        }

        private boolean hasPatterns() {
            return !patterns.isEmpty();
        }

        private String nextRelatedVariable() {
            return "m" + relatedVariables++;
        }

        private void sealRequiredPatterns() {
            requiredPatterns = patterns.size();
        }

        private int pushParameter(BindingParameter bindingParameter, BindingParameter.BindingContext bindingContext) {
            return pushParameter(bindingParameter, bindingContext, UnaryOperator.identity());
        }

        private int pushParameter(BindingParameter bindingParameter, BindingParameter.BindingContext bindingContext,
                                  UnaryOperator<QueryParameterBinding> decorator) {
            int index = position++;
            parameterBindings.add(decorator.apply(bindingParameter.bind(bindingContext.index(index).name(PARAMETER_PREFIX + index))));
            return index;
        }

        /**
         * Resolves the expression of a property path, adding relationship patterns for associations.
         *
         * @param propertyPath The property path
         * @return The expression
         */
        private String resolve(io.micronaut.data.model.PersistentPropertyPath propertyPath) {
            return propertyExpression(propertyPath, resolveVariable(propertyPath.getAssociations()));
        }

        /**
         * Resolves the variable of the graph element at the end of a chain of associations,
         * adding relationship patterns for the associations.
         *
         * @param associations The associations
         * @return The variable
         */
        private String resolveVariable(List<Association> associations) {
            String variable = ROOT;
            associationResolved |= !associations.isEmpty();
            Pattern relationshipEntityPattern = null;
            StringBuilder path = new StringBuilder();
            for (Association association : associations) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(association.getName());
                if (relationshipEntityPattern != null && CypherFragments.isTargetNode(association)) {
                    variable = relationshipEntityPattern.nodeVariable();
                    relationshipEntityPattern = null;
                    continue;
                }
                if (association.isEmbedded()) {
                    throw new IllegalArgumentException("Embedded properties are not supported by graph repositories: " + path);
                }
                if (!GraphEntities.isRelationship(association)) {
                    throw new IllegalArgumentException("Association [" + association.getName() + "] is not a @Relationship and cannot be queried");
                }
                String from = variable;
                Pattern pattern = patterns.computeIfAbsent(path.toString(), key -> newPattern(association, from));
                String relVariable = pattern.relVariable();
                if (relVariable != null) {
                    variable = relVariable;
                    relationshipEntityPattern = pattern;
                } else {
                    variable = pattern.nodeVariable();
                }
            }
            return variable;
        }

        private Pattern newPattern(Association association, String from) {
            int index = patterns.size();
            String nodeVariable = "a" + index;
            PersistentEntity target = GraphEntities.targetNodeEntity(association);
            String nodePattern = "(" + nodeVariable + labelExpression(target) + ")";
            if (GraphEntities.isRelationshipEntity(association.getAssociatedEntity())) {
                String relVariable = "ar" + index;
                return new Pattern(GraphEntities.relationshipPattern(association, from, relVariable, nodePattern), nodeVariable, relVariable);
            }
            return new Pattern(GraphEntities.relationshipPattern(association, from, null, nodePattern), nodeVariable, null);
        }

        private String propertyExpression(io.micronaut.data.model.PersistentPropertyPath propertyPath, String variable) {
            PersistentProperty property = propertyPath.getProperty();
            PersistentEntity owner = property.getOwner();
            if (owner.hasIdentity() && owner.getIdentity().getName().equals(property.getName())) {
                return identityExpression(property, variable);
            }
            if (property instanceof Association association && !association.isEmbedded()) {
                // A criterion on an association itself compares the identifier of the associated entity, as that is
                // what the argument binds to. For a relationship entity that is the relationship, its target node is
                // compared through the @TargetNode association.
                PersistentEntity associated = association.getAssociatedEntity();
                List<Association> associations = concat(propertyPath.getAssociations(), association);
                if (associated.hasIdentity()) {
                    return resolve(io.micronaut.data.model.PersistentPropertyPath.of(associations, associated.getIdentity()));
                }
                Association targetNode = GraphEntities.findTargetNode(associated);
                if (targetNode != null) {
                    associations = concat(associations, targetNode);
                }
                return resolve(io.micronaut.data.model.PersistentPropertyPath.of(associations, GraphEntities.targetNodeEntity(association).getIdentity()));
            }
            return variable + "." + GraphEntities.escapeName(GraphEntities.propertyName(property));
        }

        private static List<Association> concat(List<Association> associations, Association association) {
            List<Association> list = new ArrayList<>(associations);
            list.add(association);
            return list;
        }
    }

    /**
     * Renders expressions.
     */
    private class ExpressionRenderer implements ExpressionVisitor, GraphExpressionVisitor {
        final QueryState state;
        final StringBuilder out;
        int depth;
        private io.micronaut.data.model.@Nullable PersistentPropertyPath boundProperty;

        private ExpressionRenderer(QueryState state, StringBuilder out) {
            this.state = state;
            this.out = out;
        }

        void appendExpression(Expression<?> expression, io.micronaut.data.model.@Nullable PersistentPropertyPath boundProperty) {
            io.micronaut.data.model.PersistentPropertyPath previous = this.boundProperty;
            this.boundProperty = boundProperty;
            depth++;
            try {
                switch (expression) {
                    case BindingParameter bindingParameter -> appendParameter(bindingParameter, boundProperty, boundProperty);
                    case IExpression<?> iExpression -> iExpression.visitExpression(this);
                    default -> throw new IllegalStateException("Unsupported expression: " + expression);
                }
            } finally {
                depth--;
                this.boundProperty = previous;
            }
        }

        void appendParameter(BindingParameter bindingParameter,
                             io.micronaut.data.model.@Nullable PersistentPropertyPath in,
                             io.micronaut.data.model.@Nullable PersistentPropertyPath out) {
            if (in != null) {
                GraphEntities.requireComparable(in);
            }
            int index = state.pushParameter(bindingParameter, BindingParameter.BindingContext.create()
                .incomingMethodParameterProperty(in)
                .outgoingQueryParameterProperty(out));
            this.out.append(parameterPlaceholder(index));
        }

        @Override
        public void visit(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            out.append(state.resolve(persistentPropertyPath.getPropertyPath()));
        }

        @Override
        public void visit(PersistentEntityRoot<?> entityRoot) {
            out.append(ROOT);
        }

        @Override
        public void visit(PersistentEntitySubquery<?> subquery) {
            throw new UnsupportedOperationException("Subqueries are not supported by graph repositories");
        }

        @Override
        public void visit(LiteralExpression<?> literalExpression) {
            out.append(asLiteral(literalExpression.getValue()));
        }

        @Override
        public void visit(UnaryExpression<?> unaryExpression) {
            Expression<?> expression = unaryExpression.getExpression();
            switch (unaryExpression.getType()) {
                case AVG -> appendFunction("avg", expression);
                case SUM -> appendFunction("sum", expression);
                case MAX -> appendFunction("max", expression);
                case MIN -> appendFunction("min", expression);
                case UPPER -> appendFunction("toUpper", expression);
                case LOWER -> appendFunction("toLower", expression);
                case LENGTH -> appendFunction("size", expression);
                case COUNT -> {
                    out.append(COUNT_OPEN);
                    if (expression instanceof PersistentEntityRoot<?> && state.hasPatterns()) {
                        out.append(DISTINCT);
                    }
                    appendExpression(expression, null);
                    out.append(')');
                }
                case COUNT_DISTINCT -> {
                    out.append("count(DISTINCT ");
                    appendExpression(expression, null);
                    out.append(')');
                }
                default -> throw new UnsupportedOperationException("Unsupported expression type: " + unaryExpression.getType());
            }
        }

        private void appendFunction(String name, Expression<?> expression) {
            out.append(name).append('(');
            appendExpression(expression, boundProperty);
            out.append(')');
        }

        @Override
        public void visit(BinaryExpression<?> binaryExpression) {
            io.micronaut.data.model.PersistentPropertyPath bound = boundProperty;
            if (bound == null) {
                bound = findPropertyPath(binaryExpression.getLeft());
                if (bound == null) {
                    bound = findPropertyPath(binaryExpression.getRight());
                }
            }
            out.append('(');
            appendExpression(binaryExpression.getLeft(), bound);
            out.append(switch (binaryExpression.getType()) {
                case SUM, CONCAT -> " + ";
                case DIFF -> " - ";
                case PROD -> " * ";
                case QUOT -> " / ";
                default -> throw new UnsupportedOperationException("Unsupported binary expression: " + binaryExpression.getType());
            });
            appendExpression(binaryExpression.getRight(), bound);
            out.append(')');
        }

        @Override
        public void visit(DynamicPropertyExpression<?, ?> expression) {
            // A schemaless property is read straight off the root node; a node without it yields null
            out.append(ROOT).append('.').append(GraphEntities.escapeName(expression.getName()));
        }

        @Override
        public void visit(IdExpression<?, ?> idExpression) {
            PersistentEntity entity = state.entity;
            if (!entity.hasIdentity()) {
                throw new IllegalStateException("Entity [" + entity.getName() + "] has no identity");
            }
            out.append(identityExpression(entity.getIdentity(), ROOT));
        }

        @Override
        public void visit(FunctionExpression<?> functionExpression) {
            // The standard names Jakarta Data expressions use: Cypher concatenates with + and has length() for paths
            String name = functionExpression.getName();
            if (name.equals("CONCAT")) {
                appendConcat(functionExpression.getExpressions());
                return;
            }
            if (!FUNCTION_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("Invalid function name: " + name);
            }
            out.append(name.equals("LENGTH") ? "size" : name).append('(');
            Iterator<Expression<?>> iterator = functionExpression.getExpressions().iterator();
            while (iterator.hasNext()) {
                appendExpression(iterator.next(), boundProperty);
                if (iterator.hasNext()) {
                    out.append(", ");
                }
            }
            out.append(')');
        }

        private void appendConcat(List<Expression<?>> expressions) {
            out.append('(');
            Iterator<Expression<?>> iterator = expressions.iterator();
            while (iterator.hasNext()) {
                appendExpression(iterator.next(), boundProperty);
                if (iterator.hasNext()) {
                    out.append(" + ");
                }
            }
            out.append(')');
        }

        @Override
        public void visit(IParameterExpression<?> parameterExpression) {
            appendParameter(parameterExpression, boundProperty, boundProperty);
        }

        @Override
        public void visit(SubqueryExpression<?> subqueryExpression) {
            throw new UnsupportedOperationException("Subqueries are not supported by graph repositories");
        }

        @Override
        public void visit(CastExpression<?> castExpression) {
            Class<?> type = castExpression.getJavaType();
            String function;
            if (type == String.class) {
                function = "toString";
            } else if (type == Integer.class || type == Long.class || type == Short.class || type == int.class || type == long.class) {
                function = "toInteger";
            } else if (type == Double.class || type == Float.class || type == double.class || type == float.class) {
                function = "toFloat";
            } else if (type == Boolean.class || type == boolean.class) {
                function = "toBoolean";
            } else {
                throw new UnsupportedOperationException("Unsupported cast to: " + type.getName());
            }
            appendFunction(function, castExpression.getExpression());
        }

        @Override
        public void visit(CurrentTemporalExpression<?> currentTemporalExpression) {
            out.append(switch (currentTemporalExpression.getType()) {
                case DATE -> "date()";
                case TIME -> "localtime()";
                case TIMESTAMP -> "datetime()";
            });
        }

        io.micronaut.data.model.@Nullable PersistentPropertyPath findPropertyPath(@Nullable Expression<?> expression) {
            if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> path) {
                return path.getPropertyPath();
            }
            if (expression instanceof UnaryExpression<?> unaryExpression) {
                return findPropertyPath(unaryExpression.getExpression());
            }
            if (expression instanceof BinaryExpression<?> binaryExpression) {
                io.micronaut.data.model.PersistentPropertyPath left = findPropertyPath(binaryExpression.getLeft());
                return left != null ? left : findPropertyPath(binaryExpression.getRight());
            }
            return null;
        }
    }

    /**
     * Renders predicates.
     */
    private final class PredicateRenderer extends ExpressionRenderer implements AdvancedPredicateVisitor<io.micronaut.data.model.PersistentPropertyPath>, GraphPredicateVisitor {

        private PredicateRenderer(QueryState state, StringBuilder out) {
            super(state, out);
        }

        @Override
        public void visit(RelatedPredicate<?, ?> predicate) {
            PersistentEntity entity = state.entity;
            String type = "";
            Direction direction = Direction.UNDIRECTED;
            PersistentEntity target = null;
            String relationship = predicate.getRelationship();
            if (relationship != null) {
                PersistentProperty property = entity.getPropertyByName(relationship);
                if (!(property instanceof Association association) || !GraphEntities.isRelationship(association)) {
                    throw new IllegalArgumentException("Entity [" + entity.getName() + "] has no @Relationship property named [" + relationship + "]");
                }
                type = ":" + GraphEntities.escapeName(GraphEntities.relationshipType(association));
                direction = GraphEntities.direction(association);
                target = GraphEntities.targetNodeEntity(association);
            } else if (predicate.getTargetType() != null) {
                // Relationships of any type: the far node is of the entity the criterion names, not necessarily the root's
                Class<?> targetType = predicate.getTargetType();
                target = entity.getName().equals(targetType.getName()) ? entity : PersistentEntity.of(targetType);
            }
            String hops = "[" + type + (predicate.getMaxDepth() > 1 ? "*1.." + PathQueryDefinition.CRITERIA_DEPTH_TOKEN + predicate.getMaxDepth() : "") + "]";
            Expression<?> targetId = predicate.getTarget();
            if (targetId == null) {
                // The far node is of the entity the relationship leads to, as in a join on the same property
                String node = target != null ? "(" + labelExpression(target) + ")" : "()";
                out.append(existsPattern(relatedPattern(direction, hops, node), null));
                return;
            }
            if (target == null) {
                throw new IllegalArgumentException("A predicate on relationships of any type needs the entity of the node at the far end to match its identifier");
            }
            if (!target.hasIdentity()) {
                throw new IllegalArgumentException("Entity [" + target.getName() + "] has no identifier to match a related node by");
            }
            PersistentProperty identity = target.getIdentity();
            io.micronaut.data.model.PersistentPropertyPath idPath = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), identity);
            StringBuilder value = new StringBuilder();
            new ExpressionRenderer(state, value).appendExpression(targetId, idPath);
            if (GraphEntities.isNativeId(identity)) {
                // A database identifier is not a property, so the node needs a variable and a condition
                String variable = state.nextRelatedVariable();
                String node = "(" + variable + labelExpression(target) + ")";
                out.append(existsPattern(relatedPattern(direction, hops, node), identityExpression(identity, variable) + " = " + value));
            } else {
                String node = "(" + labelExpression(target) + " {" + GraphEntities.escapeName(GraphEntities.propertyName(identity)) + ": " + value + "})";
                out.append(existsPattern(relatedPattern(direction, hops, node), null));
            }
        }

        private String relatedPattern(Direction direction, String hops, String to) {
            return switch (direction) {
                case OUTGOING -> "(" + ROOT + ")-" + hops + "->" + to;
                case INCOMING -> "(" + ROOT + ")<-" + hops + "-" + to;
                case UNDIRECTED -> "(" + ROOT + ")-" + hops + "-" + to;
            };
        }

        @Override
        public io.micronaut.data.model.PersistentPropertyPath getRequiredProperty(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            return persistentPropertyPath.getPropertyPath();
        }

        private void visitBoolean(IExpression<Boolean> expression) {
            switch (expression) {
                case IPredicate predicate -> predicate.visitPredicate(this);
                case io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> property -> visitIsTrue(property);
                default -> throw new IllegalStateException("Unknown boolean expression: " + expression);
            }
        }

        private void visitJunction(Collection<? extends IExpression<Boolean>> predicates, String operator, String empty) {
            if (predicates.isEmpty()) {
                out.append(empty);
                return;
            }
            if (predicates.size() == 1) {
                visitBoolean(predicates.iterator().next());
                return;
            }
            out.append('(');
            Iterator<? extends IExpression<Boolean>> iterator = predicates.iterator();
            while (iterator.hasNext()) {
                visitBoolean(iterator.next());
                if (iterator.hasNext()) {
                    out.append(operator);
                }
            }
            out.append(')');
        }

        @Override
        public void visit(ConjunctionPredicate conjunction) {
            visitJunction(conjunction.getPredicates(), AND, "true");
        }

        @Override
        public void visit(DisjunctionPredicate disjunction) {
            visitJunction(disjunction.getPredicates(), " OR ", "false");
        }

        @Override
        public void visit(NegatedPredicate negate) {
            out.append(NOT_OPEN);
            visitBoolean(negate.getNegated());
            out.append(')');
        }

        @Override
        public void visit(InPredicate<?> inPredicate) {
            visitIn(inPredicate.getExpression(), inPredicate.getValues(), false);
        }

        @Override
        public void visitIn(Expression<?> expression, Collection<?> values, boolean negated) {
            io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(expression);
            if (negated) {
                out.append(NOT_OPEN);
            }
            appendExpression(expression, bound);
            out.append(" IN ");
            if (values.size() == 1 && values.iterator().next() instanceof BindingParameter bindingParameter) {
                appendParameter(bindingParameter, bound, bound);
            } else {
                out.append('[');
                Iterator<?> iterator = values.iterator();
                while (iterator.hasNext()) {
                    Object value = iterator.next();
                    if (value instanceof Expression<?> e) {
                        appendExpression(e, bound);
                    } else {
                        out.append(asLiteral(value));
                    }
                    if (iterator.hasNext()) {
                        out.append(", ");
                    }
                }
                out.append(']');
            }
            if (negated) {
                out.append(')');
            }
        }

        private void appendComparison(Expression<?> left, String operator, Expression<?> right, boolean ignoreCase) {
            io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(left);
            if (bound == null) {
                bound = findPropertyPath(right);
            }
            if (ignoreCase) {
                out.append(TO_LOWER);
                appendExpression(left, bound);
                out.append(')').append(operator).append(TO_LOWER);
                appendExpression(right, bound);
                out.append(')');
            } else {
                appendExpression(left, bound);
                out.append(operator);
                appendExpression(right, bound);
            }
        }

        @Override
        public void visitIdEquals(Expression<?> expression) {
            PersistentEntity entity = state.entity;
            if (!entity.hasIdentity()) {
                throw new IllegalStateException("Entity [" + entity.getName() + "] has no identity");
            }
            io.micronaut.data.model.PersistentPropertyPath idPath = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), entity.getIdentity());
            out.append(identityExpression(entity.getIdentity(), ROOT)).append(" = ");
            appendExpression(expression, idPath);
        }

        @Override
        public void visitEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            appendComparison(leftExpression, " = ", rightExpression, ignoreCase);
        }

        @Override
        public void visitNotEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            appendComparison(leftExpression, " <> ", rightExpression, ignoreCase);
        }

        @Override
        public void visitGreaterThan(Expression<?> leftExpression, Expression<?> rightExpression) {
            appendComparison(leftExpression, " > ", rightExpression, false);
        }

        @Override
        public void visitGreaterThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
            appendComparison(leftExpression, " >= ", rightExpression, false);
        }

        @Override
        public void visitLessThan(Expression<?> leftExpression, Expression<?> rightExpression) {
            appendComparison(leftExpression, " < ", rightExpression, false);
        }

        @Override
        public void visitLessThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
            appendComparison(leftExpression, " <= ", rightExpression, false);
        }

        @Override
        public void visitStartsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            appendComparison(leftExpression, " STARTS WITH ", expression, ignoreCase);
        }

        @Override
        public void visitEndsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            appendComparison(leftExpression, " ENDS WITH ", expression, ignoreCase);
        }

        @Override
        public void visitContains(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            appendComparison(leftExpression, " CONTAINS ", expression, ignoreCase);
        }

        @Override
        public void visitRegexp(Expression<?> leftExpression, Expression<?> expression) {
            appendComparison(leftExpression, " =~ ", expression, false);
        }

        @Override
        public void visitArrayContains(Expression<?> leftExpression, Expression<?> expression) {
            io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(leftExpression);
            appendExpression(expression, bound);
            out.append(" IN ");
            appendExpression(leftExpression, bound);
        }

        @Override
        public void visitInBetween(Expression<?> value, Expression<?> from, Expression<?> to, boolean negated) {
            if (negated) {
                out.append("NOT ");
            }
            out.append('(');
            appendComparison(value, " >= ", from, false);
            out.append(AND);
            appendComparison(value, " <= ", to, false);
            out.append(')');
        }

        @Override
        public void visitIsNull(Expression<?> expression) {
            String pattern = relationshipExistsPattern(expression);
            if (pattern != null) {
                out.append("NOT ").append(pattern);
                return;
            }
            appendExpression(expression, null);
            out.append(" IS NULL");
        }

        @Override
        public void visitIsNotNull(Expression<?> expression) {
            String pattern = relationshipExistsPattern(expression);
            if (pattern != null) {
                out.append(pattern);
                return;
            }
            appendExpression(expression, null);
            out.append(" IS NOT NULL");
        }

        @Override
        public void visitIsTrue(Expression<?> expression) {
            appendExpression(expression, null);
            out.append(" = true");
        }

        @Override
        public void visitIsFalse(Expression<?> expression) {
            appendExpression(expression, null);
            out.append(" = false");
        }

        @Override
        public void visitIsEmpty(Expression<?> expression) {
            String pattern = relationshipExistsPattern(expression);
            if (pattern != null) {
                out.append("NOT ").append(pattern);
                return;
            }
            StringBuilder e = new StringBuilder();
            new ExpressionRenderer(state, e).appendExpression(expression, null);
            out.append('(').append(e).append(" IS NULL OR size(").append(e).append(") = 0)");
        }

        @Override
        public void visitIsNotEmpty(Expression<?> expression) {
            String pattern = relationshipExistsPattern(expression);
            if (pattern != null) {
                out.append(pattern);
                return;
            }
            StringBuilder e = new StringBuilder();
            new ExpressionRenderer(state, e).appendExpression(expression, null);
            out.append('(').append(e).append(" IS NOT NULL AND size(").append(e).append(") > 0)");
        }

        /**
         * A null or emptiness check on a relationship asks whether the node has any such relationship,
         * which is a pattern predicate rather than a property check.
         *
         * @param expression The expression
         * @return The pattern, or null if the expression is not a relationship
         */
        private @Nullable String relationshipExistsPattern(Expression<?> expression) {
            if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
                io.micronaut.data.model.PersistentPropertyPath propertyPath = persistentPropertyPath.getPropertyPath();
                if (propertyPath.getProperty() instanceof Association association
                    && !association.isEmbedded()
                    && GraphEntities.isRelationship(association)) {
                    String variable = state.resolveVariable(propertyPath.getAssociations());
                    return GraphEntities.relationshipPattern(association, variable, null, "()");
                }
            }
            return null;
        }

        /**
         * Cypher has no {@code LIKE}: the pattern is matched as an anchored regular expression. A literal pattern
         * is translated when the query is built, one bound at runtime by {@link LikePatternConverter} at bind time.
         *
         * @param likePredicate The predicate
         */
        @Override
        public void visit(LikePredicate likePredicate) {
            Expression<String> expression = likePredicate.getExpression();
            io.micronaut.data.model.PersistentPropertyPath bound = findPropertyPath(expression);
            Character escape = likeEscape(likePredicate.getEscapeChar());
            String flags = likePredicate.isCaseInsensitive() ? caseInsensitiveLikeFlags() : "(?s)";
            if (likePredicate.isNegated()) {
                out.append(NOT_OPEN);
            }
            appendExpression(expression, bound);
            out.append(" =~ ");
            Expression<String> pattern = likePredicate.getPattern();
            if (pattern instanceof LiteralExpression<?> literal) {
                out.append(asLiteral(flags + likeRegex(String.valueOf(literal.getValue()), escape)));
            } else if (pattern instanceof BindingParameter bindingParameter) {
                int index = state.pushParameter(bindingParameter, BindingParameter.BindingContext.create()
                        .incomingMethodParameterProperty(bound)
                        .outgoingQueryParameterProperty(bound),
                    binding -> likeBinding(binding, escape));
                out.append('(').append(CypherFragments.quote(flags)).append(" + ").append(parameterPlaceholder(index)).append(')');
            } else {
                throw new UnsupportedOperationException("Unsupported LIKE pattern: " + pattern);
            }
            if (likePredicate.isNegated()) {
                out.append(')');
            }
        }

        private QueryParameterBinding likeBinding(QueryParameterBinding binding, char escape) {
            if (binding.getValue() instanceof String pattern) {
                // A runtime literal: the pattern is known, so bind the regular expression in its place
                return new LikeParameterBinding(binding, likeRegex(pattern, escape), null);
            }
            if (escape != LikePatternConverter.DEFAULT_ESCAPE) {
                throw new UnsupportedOperationException("A LIKE pattern bound as a method argument uses the escape character '\\', not '" + escape + "'");
            }
            return new LikeParameterBinding(binding, null, likePatternConverter());
        }

        /**
         * The escape character is the one declared by the predicate, and {@code \\} otherwise, wherever the pattern
         * comes from.
         */
        private char likeEscape(@Nullable Expression<Character> escapeChar) {
            if (escapeChar == null) {
                return LikePatternConverter.DEFAULT_ESCAPE;
            }
            Object value = null;
            if (escapeChar instanceof LiteralExpression<?> literal) {
                value = literal.getValue();
            } else if (escapeChar instanceof BindingParameter bindingParameter) {
                // A runtime literal carries its value; the escape character is not a query parameter
                value = bindingParameter.bind(BindingParameter.BindingContext.create()).getValue();
            }
            if (value instanceof Character c) {
                return c;
            }
            if (value instanceof String s && !s.isEmpty()) {
                return s.charAt(0);
            }
            throw new UnsupportedOperationException("The escape character of a LIKE pattern must be a literal: the pattern is translated to a regular expression before the query runs");
        }

        @Override
        public void visit(ExistsSubqueryPredicate existsSubqueryPredicate) {
            throw new UnsupportedOperationException("Subqueries are not supported by graph repositories");
        }
    }

    /**
     * Renders the {@code RETURN} items of a projection.
     */
    private final class SelectionRenderer extends ExpressionRenderer implements SelectionVisitor {
        private boolean entity;
        private boolean literal;
        private boolean rootOnly = true;
        private @Nullable String alias;
        private final List<ProjectedItem> items = new ArrayList<>();
        private int itemStart;

        private SelectionRenderer(QueryState state) {
            super(state, new StringBuilder());
        }

        @Override
        public void visit(AliasedSelection<?> aliasedSelection) {
            String previous = alias;
            alias = aliasedSelection.getAlias();
            aliasedSelection.getSelection().visitSelection(this);
            alias = previous;
        }

        @Override
        public void visit(CompoundSelection<?> compoundSelection) {
            Iterator<Selection<?>> iterator = compoundSelection.getCompoundSelectionItems().iterator();
            while (iterator.hasNext()) {
                Selection<?> selection = iterator.next();
                if (selection instanceof ISelection<?> iSelection) {
                    if (depth == 0) {
                        itemStart = out.length();
                    }
                    iSelection.visitSelection(this);
                } else {
                    throw new IllegalStateException("Unknown selection: " + selection);
                }
                if (iterator.hasNext()) {
                    out.append(", ");
                }
            }
        }

        @Override
        public void visit(PersistentEntityRoot<?> entityRoot) {
            if (depth == 0) {
                entity = true;
            } else {
                super.visit(entityRoot);
            }
        }

        @Override
        public void visit(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            io.micronaut.data.model.PersistentPropertyPath propertyPath = persistentPropertyPath.getPropertyPath();
            if (!propertyPath.getAssociations().isEmpty()) {
                rootOnly = false;
            }
            super.visit(persistentPropertyPath);
            if (depth == 0) {
                // A joined property is named after its path, so that it does not collide with a root property of the same name
                appendAlias(propertyPath.getPath().replace('.', '_'));
            }
        }

        @Override
        public void visit(UnaryExpression<?> unaryExpression) {
            super.visit(unaryExpression);
            if (depth == 0) {
                appendAlias(RESULT);
            }
        }

        @Override
        public void visit(IdExpression<?, ?> idExpression) {
            super.visit(idExpression);
            if (depth == 0) {
                appendAlias(state.entity.getIdentity().getName());
            }
        }

        @Override
        public void visit(LiteralExpression<?> literalExpression) {
            super.visit(literalExpression);
            if (depth == 0) {
                literal = true;
                appendAlias(RESULT);
            }
        }

        @Override
        public void visit(BinaryExpression<?> binaryExpression) {
            super.visit(binaryExpression);
            if (depth == 0) {
                appendAlias(RESULT);
            }
        }

        @Override
        public void visit(FunctionExpression<?> functionExpression) {
            super.visit(functionExpression);
            if (depth == 0) {
                appendAlias(RESULT);
            }
        }

        @Override
        public void visit(DynamicPropertyExpression<?, ?> expression) {
            super.visit(expression);
            if (depth == 0) {
                appendAlias(expression.getName());
            }
        }

        private void appendAlias(String defaultAlias) {
            String expression = out.substring(itemStart);
            String escapedAlias = GraphEntities.escapeName(alias != null ? alias : defaultAlias);
            items.add(new ProjectedItem(expression, escapedAlias));
            out.append(" AS ").append(escapedAlias);
        }
    }

    /**
     * A top-level item of a {@code RETURN} clause.
     *
     * @param expression The rendered expression
     * @param alias      The rendered alias
     */
    private record ProjectedItem(String expression, String alias) {
    }
}
