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
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.annotation.DynamicAttributes;
import io.micronaut.data.graph.annotation.DynamicRelationships;
import io.micronaut.data.graph.annotation.Labels;
import io.micronaut.data.graph.annotation.PropertyGraph;
import io.micronaut.data.graph.annotation.TargetNode;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.criteria.DynamicPropertyExpression;
import io.micronaut.data.graph.model.criteria.GraphExpressionVisitor;
import io.micronaut.data.graph.model.criteria.GraphPredicateVisitor;
import io.micronaut.data.graph.model.criteria.RelatedPredicate;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.jpa.criteria.IExpression;
import io.micronaut.data.model.jpa.criteria.IPredicate;
import io.micronaut.data.model.jpa.criteria.ISelection;
import io.micronaut.data.model.jpa.criteria.PersistentAssociationPath;
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot;
import io.micronaut.data.model.jpa.criteria.PersistentEntitySubquery;
import io.micronaut.data.model.jpa.criteria.impl.DefaultOrder;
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
import io.micronaut.data.model.query.builder.GeneratedEntityUpdateQueryDefinition;
import io.micronaut.data.model.query.builder.QueryParameterBinding;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.impl.AdvancedPredicateVisitor;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.micronaut.data.graph.model.query.builder.OracleSqlFragments.alias;
import static io.micronaut.data.graph.model.query.builder.OracleSqlFragments.castType;
import static io.micronaut.data.graph.model.query.builder.OracleSqlFragments.functionName;
import static io.micronaut.data.graph.model.query.builder.OracleSqlFragments.jsonPath;
import static io.micronaut.data.graph.model.query.builder.OracleSqlFragments.jsonReturning;
import static io.micronaut.data.graph.model.query.builder.OracleSqlFragments.literal;

/**
 * Builds queries for Oracle property graphs, which are defined over tables with {@code CREATE PROPERTY GRAPH}.
 * Queries are compiled to SQL/PGQ {@code GRAPH_TABLE} queries, the property graph queries of the SQL standard.
 * The graph is set with {@link PropertyGraph} on the repository.
 *
 * <p>Every returned column is aliased {@code "<variable>__<property>"} so that the runtime can rebuild the nodes,
 * with {@code ID_} and {@code LABEL_} holding the identifier and label of a node. Writes are SQL on the vertex
 * tables, and relationships are written to their edge tables with SQL, through a JDBC or R2DBC repository.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@Introspected
public class OracleGraphQueryBuilder implements GraphQueryBuilder {

    /**
     * Separates the variable from the property in a column alias.
     */
    public static final String SEPARATOR = "__";
    /**
     * The suffix of the column holding the identifier of a node.
     */
    public static final String ID_COLUMN = "ID_";
    /**
     * The suffix of the column holding the label of a node.
     */
    public static final String LABEL_COLUMN = "LABEL_";
    /**
     * The suffix of the column holding the schemaless properties of a node, stored as a JSON object.
     */
    public static final String DYNAMIC_ATTRIBUTES_COLUMN = "DYN_";
    /**
     * The suffix of the column holding the type of a relationship.
     */
    public static final String TYPE_COLUMN = "TYPE_";
    /**
     * The suffix of the column saying whether an undirected relationship was matched starting from its source, holding 1 or 0.
     */
    public static final String FORWARD_COLUMN = "FORWARD_";
    /**
     * The column holding the number of the match of a path step.
     */
    public static final String PATH_MATCH_COLUMN = "p" + SEPARATOR + "M_";
    /**
     * The column holding the position of a path step.
     */
    public static final String PATH_STEP_COLUMN = "p" + SEPARATOR + "I_";
    /**
     * The variable of the node a path step starts at.
     */
    public static final String STEP_START = "v1";
    /**
     * The variable of the node a path step ends at.
     */
    public static final String STEP_END = "v2";

    private static final String ROOT = "n";
    private static final String START = "s";
    private static final String END = "t";
    private static final String EDGE = "x";
    private static final String PATH_EDGE = "e";
    private static final String RESULT = "result";
    private static final String COUNT_AS = "COUNT(*) AS ";
    private static final String LOWER = "LOWER(";
    private static final String AND = " AND ";
    private static final String IS_LABELED = " IS LABELED ";
    private static final String EDGE_TABLE_WRITES = "with SQL, for example through a JDBC or R2DBC repository of the edge table";
    private static final String READ_ONLY = "Oracle property graphs are views over tables: nodes are written to their vertex tables with SQL, "
        + "and relationships to their edge tables " + EDGE_TABLE_WRITES;
    private static final String ESCAPE = "\\";

    /**
     * Builds the SQL that writes the vertex tables of nodes, as Micronaut Data JDBC does.
     */
    private final SqlQueryBuilder sqlQueryBuilder = new SqlQueryBuilder(Dialect.ORACLE);

    private final String graph;

    /**
     * @param repositoryMetadata The annotation metadata of the repository
     */
    public OracleGraphQueryBuilder(AnnotationMetadata repositoryMetadata) {
        this.graph = graphName(repositoryMetadata.stringValue(PropertyGraph.class).filter(s -> !s.isBlank()).orElse("graph"));
    }

    @Override
    public boolean usesDollarParameters() {
        return false;
    }

    @Override
    public @Nullable QueryResult buildInsert(AnnotationMetadata repositoryMetadata, InsertQueryDefinition definition) {
        PersistentEntity entity = definition.persistentEntity();
        if (definition.returning()) {
            checkReturnsEntity(entity);
        }
        return sqlQueryBuilder.buildInsert(repositoryMetadata, new VertexInsert(OracleVertexTableEntity.of(entity), definition.returning()));
    }

    @Override
    public QueryResult buildUpdate(AnnotationMetadata annotationMetadata, UpdateQueryDefinition definition) {
        PersistentEntity entity = definition.persistentEntity();
        if (definition.returningSelection() instanceof PersistentEntityRoot<?>) {
            checkReturnsEntity(entity);
        }
        boolean generated = definition instanceof GeneratedEntityUpdateQueryDefinition generatedUpdate && generatedUpdate.isGeneratedEntityUpdate();
        Map<String, Object> columns = new LinkedHashMap<>();
        definition.propertiesToUpdate().forEach((path, value) -> {
            int dot = path.indexOf('.');
            String name = dot == -1 ? path : path.substring(0, dot);
            PersistentProperty property = entity.getPropertyByName(name);
            if (property == null || !GraphEntities.isSingleRelationship(property)) {
                columns.put(path, value);
            } else if (!generated) {
                throw new IllegalArgumentException("Cannot update the relationship [" + name + "] of [" + entity.getName() + "]: " + READ_ONLY);
            }
        });
        if (columns.isEmpty() && generated && entity.hasIdentity()) {
            // A node whose only properties are relationships: the update sets its identifier, as it does for an entity
            // that has no other property. The binding of the value follows the property it is set to.
            columns.put(entity.getIdentity().getName(), definition.propertiesToUpdate().values().iterator().next());
        }
        return sqlQueryBuilder.buildUpdate(annotationMetadata, new VertexUpdate(definition, OracleVertexTableEntity.of(entity), columns, generated));
    }

    @Override
    public QueryResult buildDelete(AnnotationMetadata annotationMetadata, DeleteQueryDefinition definition) {
        PersistentEntity entity = definition.persistentEntity();
        if (definition.returningSelection() instanceof PersistentEntityRoot<?>) {
            checkReturnsEntity(entity);
        }
        return sqlQueryBuilder.buildDelete(annotationMetadata, new VertexDelete(definition, OracleVertexTableEntity.of(entity)));
    }

    /**
     * The result mapper of SQL writes reads a single relationship from a foreign key column, which a vertex table does not have.
     */
    private static void checkReturnsEntity(PersistentEntity entity) {
        if (OracleVertexTableEntity.of(entity) != entity) {
            throw new IllegalArgumentException("Cannot return the entity [" + entity.getName() + "] from a write: "
                + "its single relationship has no column in the vertex table. Return a property instead");
        }
    }

    /**
     * Fails a write of the row of a node that holds relationships: a single relationship that is set, or a collection,
     * map, iterable or array of relationships that is not empty, including a
     * {@link DynamicRelationships} map. The write would lose them, as each relationship is a row of an edge table.
     * A null or empty relationship property is allowed: a relationship read from the graph is never filled, as queries
     * return node columns only, so a node read from the graph can be written again.
     *
     * @param entity The entity
     * @param instance The node
     * @param <T> The type of the entity
     */
    @SuppressWarnings("unchecked")
    public static <T> void checkVertexWrite(RuntimePersistentEntity<T> entity, Object instance) {
        for (RuntimePersistentProperty<T> property : entity.getPersistentProperties()) {
            boolean relationship = property instanceof Association association && GraphEntities.isRelationship(association);
            boolean dynamic = property.getAnnotationMetadata().hasAnnotation(DynamicRelationships.class);
            if (!relationship && !dynamic) {
                continue;
            }
            Object value = property.getProperty().get((T) instance);
            if (value == null) {
                continue;
            }
            if (GraphEntities.isSingleRelationship(property)) {
                throw new DataAccessException("Cannot write [" + entity.getName() + "] with its relationship [" + property.getName() + "] set, it would be lost: "
                    + "write the relationship to its edge table " + EDGE_TABLE_WRITES + ", and clear the property");
            }
            if (!isEmptyRelationships(value)) {
                throw new DataAccessException("Cannot write [" + entity.getName() + "] with its relationships [" + property.getName() + "] not empty, they would be lost: "
                    + "write the relationships to their edge table " + EDGE_TABLE_WRITES + ", and leave the collection empty");
            }
        }
    }

    private static boolean isEmptyRelationships(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        if (value instanceof Iterable<?> iterable) {
            return !iterable.iterator().hasNext();
        }
        if (value.getClass().isArray()) {
            return java.lang.reflect.Array.getLength(value) == 0;
        }
        return false;
    }

    @Override
    public String buildWriteNodeQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildDeleteByIdQuery(PersistentEntity entity) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildDeleteAllQuery(PersistentEntity entity) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildLinkQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                 List<String> propertyNames, @Nullable PersistentProperty relationshipIdentity) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildCreateLinkQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                       List<String> propertyNames, PersistentProperty relationshipIdentity) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildUpdateLinkQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                       List<String> propertyNames, PersistentProperty relationshipIdentity) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildUnlinkOthersQuery(Association association, PersistentEntity owner, PersistentEntity target) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String buildUnlinkOtherRelationshipsQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                                     @Nullable PersistentProperty relationshipIdentity) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public String rootIdentityExpression(PersistentProperty identity) {
        return property(ROOT, identity);
    }

    @Override
    public String buildLimitAndOffset(long limit, long offset) {
        StringBuilder sb = new StringBuilder();
        if (offset > 0) {
            sb.append(" OFFSET ").append(offset).append(" ROWS");
        }
        if (limit > 0) {
            sb.append(" FETCH NEXT ").append(limit).append(" ROWS ONLY");
        }
        return sb.toString();
    }

    @Override
    public String buildFindByIdQuery(PersistentEntity entity) {
        Query query = new Query(entity);
        query.where.append(property(ROOT, identity(entity))).append(" = ?");
        query.entityColumns(ROOT, entity);
        return query.render(false);
    }

    @Override
    public @Nullable String buildFindExistingIdsQuery(PersistentEntity entity) {
        PersistentProperty identity = entity.hasIdentity() ? entity.getIdentity() : null;
        if (identity == null || GraphEntities.isNativeId(identity)) {
            return null;
        }
        Query query = new Query(entity);
        String idExpression = property(ROOT, identity);
        query.where.append(idExpression).append(" IN ($").append(CypherQueryBuilder.IDS_PARAMETER).append(')');
        query.select.add(query.ref(idExpression) + " AS " + alias(CypherQueryBuilder.ID_PARAMETER));
        return query.render(false);
    }

    @Override
    public String buildFindAllQuery(PersistentEntity entity) {
        Query query = new Query(entity);
        query.entityColumns(ROOT, entity);
        return query.render(false);
    }

    @Override
    public String buildCountAllQuery(PersistentEntity entity) {
        Query query = new Query(entity);
        query.select.add(COUNT_AS + alias(RESULT));
        query.ref(property(ROOT, identity(entity)));
        return query.render(false);
    }

    @Override
    public QueryResult buildSelect(AnnotationMetadata annotationMetadata, SelectQueryDefinition definition) {
        PersistentEntity entity = definition.persistentEntity();
        for (JoinPath joinPath : definition.getJoinPaths()) {
            if (joinPath.getJoinType().isFetch()) {
                throw new UnsupportedOperationException("Fetching relationships with @Join is not supported for Oracle property graphs: " + joinPath.getPath());
            }
        }
        Query query = new Query(entity);
        SelectionRenderer selectionRenderer = new SelectionRenderer(query);
        // The selection and the sort come first, so that a filter on relationships the selection does not return can
        // become a subquery: it then keeps each node once, where the patterns of the graph table give a row per match
        appendSelection(query, selectionRenderer, definition);
        appendOrderBy(query, definition.order());
        Query filter = query.subquery("f");
        appendFilter(filter, definition);
        if (filter.patterns.isEmpty()) {
            query.inline(filter);
        } else if (query.patterns.isEmpty()) {
            query.semiJoin(filter);
        } else {
            // The relationships returned are the ones the filter matches. The graph table renders its conditions before
            // its columns, so their parameters come first.
            List<Parameter> columnParameters = List.copyOf(query.parameters);
            query.parameters.clear();
            appendFilter(query, definition);
            query.parameters.addAll(columnParameters);
        }
        boolean distinct = definition.isDistinct() || (selectionRenderer.entity && !query.patterns.isEmpty());
        if (distinct) {
            requireSelectedOrders(query);
        }
        String text = query.render(distinct);
        if (definition.offset() > 0 || definition.limit() > 0) {
            text += buildLimitAndOffset(definition.limit(), Math.max(definition.offset(), 0));
        } else if (selectionRenderer.literal) {
            text += buildLimitAndOffset(1, 0);
        }
        return QueryResult.of(text, List.of(text), query.bindings(), Map.of());
    }

    private void appendFilter(Query query, SelectQueryDefinition definition) {
        appendPredicate(query, definition.predicate());
        for (JoinPath joinPath : definition.getJoinPaths()) {
            if (joinPath.getJoinType() == Join.Type.INNER) {
                // An inner join keeps only the nodes that have the relationship, and needs a pattern if no criterion added one
                query.resolveVariable(List.of(joinPath.getAssociationPath()));
            }
        }
        if (definition.root() instanceof PersistentEntityRoot<?> root) {
            requireDeclaredInnerJoins(query, root.getPersistentJoins());
        }
    }

    private static void appendSelection(Query query, SelectionRenderer selectionRenderer, SelectQueryDefinition definition) {
        Selection<?> selection = definition.selection();
        if (selection instanceof ISelection<?> iSelection) {
            iSelection.visitSelection(selectionRenderer);
        } else {
            selectionRenderer.entity = true;
        }
        if (selectionRenderer.entity) {
            query.entityColumns(ROOT, query.entity);
        }
    }

    /**
     * The join paths report an inner join outside the selection as a default join, so counts and scalar projections
     * check the declared joins, which keeps them in line with the query for the entity.
     */
    private static void requireDeclaredInnerJoins(Query query, Collection<? extends PersistentAssociationPath<?, ?>> joins) {
        for (PersistentAssociationPath<?, ?> join : joins) {
            if (join.getAssociationJoinType() == Join.Type.INNER) {
                query.resolveVariable(join.asPath());
            }
            requireDeclaredInnerJoins(query, join.getPersistentJoins());
        }
    }

    private void appendPredicate(Query query, @Nullable Predicate predicate) {
        if (predicate == null) {
            return;
        }
        if (!(predicate instanceof IPredicate iPredicate)) {
            throw new IllegalStateException("Unsupported predicate: " + predicate);
        }
        iPredicate.visitPredicate(new PredicateRenderer(query, query.where));
    }

    private void appendOrderBy(Query query, @Nullable List<Order> orders) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        StringBuilder orderBy = new StringBuilder();
        int sorts = 0;
        for (Order order : orders) {
            if (!orderBy.isEmpty()) {
                orderBy.append(", ");
            }
            boolean ignoreCase = order instanceof DefaultOrder<?> defaultOrder && defaultOrder.isIgnoreCase();
            String direction = (order.isAscending() ? " ASC" : " DESC") + nullPrecedence(order);
            if (order.getExpression() instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> path
                && isRelationship(path.getPropertyPath())) {
                String sort = relationshipSort(query, path, order.isAscending(), ignoreCase, sorts++);
                query.orderExpressions.add(sort);
                orderBy.append(sort).append(direction);
                continue;
            }
            StringBuilder expression = new StringBuilder();
            new ExpressionRenderer(query, expression) {
                @Override
                public void visit(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
                    requireNodeSort(persistentPropertyPath.getPropertyPath());
                    super.visit(persistentPropertyPath);
                }
            }.appendExpression(order.getExpression());
            String ref = query.ref(expression.toString());
            query.orderExpressions.add(ref);
            orderBy.append(ignoreCase ? LOWER + ref + ")" : ref).append(direction);
        }
        query.orderBy = orderBy.toString();
    }

    private static String nullPrecedence(Order order) {
        if (order instanceof DefaultOrder<?> defaultOrder && defaultOrder.getNullPrecedence() != null) {
            return switch (defaultOrder.getNullPrecedence()) {
                case FIRST -> " NULLS FIRST";
                case LAST -> " NULLS LAST";
                case NONE -> "";
            };
        }
        return "";
    }

    /**
     * Oracle sorts the rows of SELECT DISTINCT by the expressions it selects only (ORA-01791), so a distinct projection
     * sorted on anything else is rejected when the query is built. A distinct query for nodes selects every column.
     */
    private static void requireSelectedOrders(Query query) {
        if (query.select.isEmpty()) {
            return;
        }
        for (String expression : query.orderExpressions) {
            boolean selected = false;
            for (String item : query.select) {
                selected |= item.startsWith(expression + " AS ");
            }
            if (!selected) {
                throw new IllegalArgumentException("Cannot sort a distinct projection on an expression it does not select: "
                    + "Oracle sorts the rows of SELECT DISTINCT by the selected expressions only. Select what the query is sorted on, or sort on a selected property");
            }
        }
    }

    /**
     * Sorts on a relationship with a subquery outside GRAPH_TABLE, which keeps the nodes without the relationship, as
     * the patterns of GRAPH_TABLE are required. A node with several relationships sorts by the lowest value ascending
     * and the highest descending.
     */
    private String relationshipSort(Query query, io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> path,
                                    boolean ascending, boolean ignoreCase, int index) {
        Query sort = query.subquery("o" + index + "_");
        String value = sort.ref(sort.resolve(path.getPropertyPath()));
        String id = sort.rootId();
        sort.select.add((ascending ? "MIN(" : "MAX(") + (ignoreCase ? LOWER + value + ")" : value) + ")");
        sort.outer.add(id + " = " + query.rootId());
        return "(" + sort.render(false) + ")";
    }

    private static boolean isRelationship(io.micronaut.data.model.PersistentPropertyPath path) {
        boolean association = path.getProperty() instanceof Association target && !target.isEmbedded();
        return association || !path.getAssociations().isEmpty();
    }

    /**
     * Every pattern of a query is required, as GRAPH_TABLE has no {@code OPTIONAL MATCH}, so sorting on a relationship
     * expression would drop the nodes without it. A relationship property is sorted with a subquery instead.
     */
    private static void requireNodeSort(io.micronaut.data.model.PersistentPropertyPath path) {
        if (isRelationship(path)) {
            throw new UnsupportedOperationException("Sorting on a relationship is only supported for Oracle property graphs on a property of the relationship, as GRAPH_TABLE has no OPTIONAL MATCH and would drop the nodes without the relationship: " + path.getPath());
        }
    }

    @Override
    public QueryResult buildPathQuery(PathQueryDefinition definition) {
        PersistentEntity entity = definition.entity();
        String types = edgeTypes(definition.relationships());
        if (definition.kind() == PathQueryDefinition.Kind.RELATIONSHIPS) {
            return buildRelationshipsQuery(definition, entity, types);
        }
        requireMaxDepth(definition);
        if (definition.hasDifferentEndEntity()) {
            throw new IllegalArgumentException("Oracle property graph path finders match paths between nodes of the repository entity, the end node cannot be a ["
                + definition.endNodeEntity().getName() + "]");
        }
        // A @PathLimit argument wins over @PathLimit(n) on the method, as it does for Cypher: the runtime renders it
        // in place of the token, capped by micronaut.data.graph.max-path-depth
        String quantifier = "{1," + (definition.maxDepthBound() ? PathQueryDefinition.PATH_LIMIT_TOKEN : String.valueOf(definition.maxDepth())) + "}";
        Query query = new Query(entity);
        boolean elements = definition.result() == PathQueryDefinition.Result.ELEMENTS;
        if (elements && definition.kind() != PathQueryDefinition.Kind.ALL) {
            throw new IllegalArgumentException("Shortest paths are not supported by the SQL/PGQ dialect, which has no shortest path search: return every path up to the depth with findAllPaths");
        }
        // SQL/PGQ iterates the steps with variables of their own, so the edge of the pattern takes another name
        query.pattern = pathPattern(definition, definition.direction(), node(START, entity), edge(PATH_EDGE, types, "") + quantifier, node(END, entity));
        if (elements) {
            appendStepColumns(query, definition, entity);
        } else {
            String result = definition.result() == PathQueryDefinition.Result.COUNT ? COUNT_AS : "1 AS ";
            query.select.add(result + alias(RESULT));
            query.ref(property(START, identity(entity)));
        }
        endpoints(query, definition, entity);
        excludeRepeats(query, definition, entity);
        String text = query.render(false);
        if (definition.result() == PathQueryDefinition.Result.EXISTS) {
            text += buildLimitAndOffset(1, 0);
        }
        return QueryResult.of(text, List.of(text), query.bindings(), Map.of());
    }

    private void excludeRepeats(Query query, PathQueryDefinition definition, PersistentEntity entity) {
        if (definition.start() != null && definition.end() != null && definition.kind() != PathQueryDefinition.Kind.ALL) {
            // A shortest path from a node to itself is the empty path, so the shortest kinds exclude it as the Cypher
            // builder does with s <> e: existsPath(a, a) is false, while the ALL kind of countPaths(a, a) counts the
            // cycles through a (the quantifier starts at one step, so no path of length zero is counted)
            PersistentProperty identity = identity(entity);
            query.and(property(START, identity) + " <> " + property(END, identity));
        }
        // SQL/PGQ matches walks, which may take an edge more than once, while a Cypher path takes each relationship
        // once, so the match keeps the walks whose edges are distinct
        String edgeId = "JSON_SERIALIZE(EDGE_ID(" + PATH_EDGE + "))";
        query.and("COUNT(DISTINCT " + edgeId + ") = COUNT(" + edgeId + ")");
    }

    private void appendStepColumns(Query query, PathQueryDefinition definition, PersistentEntity entity) {
        query.rowsPer = "ONE ROW PER STEP (" + STEP_START + ", " + EDGE + ", " + STEP_END + ")";
        // SQL/PGQ numbers the match without a variable
        query.column("MATCHNUM()", PATH_MATCH_COLUMN);
        query.column("ELEMENT_NUMBER(" + EDGE + ")", PATH_STEP_COLUMN);
        query.entityColumns(STEP_START, entity);
        query.entityColumns(STEP_END, entity);
        Set<String> types = new LinkedHashSet<>();
        for (Association relationship : definition.relationships()) {
            types.add(GraphEntities.relationshipType(relationship));
        }
        if (types.size() == 1) {
            query.column(literal(types.iterator().next()), EDGE + SEPARATOR + TYPE_COLUMN);
        } else if (types.isEmpty()) {
            throw new IllegalArgumentException("Paths over any relationship type are not supported by the SQL/PGQ dialect, which cannot read the label of an edge: name the relationships of the path");
        } else {
            // SQL/PGQ has no function returning the label, so each step tests the labels of the path
            StringBuilder type = new StringBuilder("CASE");
            for (String name : types) {
                type.append(" WHEN ").append(EDGE).append(IS_LABELED).append(identifier(name)).append(" THEN ").append(literal(name));
            }
            query.column(type.append(" END").toString(), EDGE + SEPARATOR + TYPE_COLUMN);
        }
        if (definition.direction() != Direction.OUTGOING) {
            // The vertices of a step follow the walk, which may take an edge from its destination
            query.column(forward(STEP_START, EDGE), EDGE + SEPARATOR + FORWARD_COLUMN);
        }
        appendStepProperties(query, definition.relationships());
        // SQL/PGQ orders the rows of the graph table by their columns
        query.orderBy = alias(PATH_MATCH_COLUMN) + ", " + alias(PATH_STEP_COLUMN);
    }

    /**
     * The identifiers and properties of the relationship entities of a path. A step over another edge has none of
     * them, as SQL/PGQ reads a property that the label of an edge does not expose as null.
     */
    private static void appendStepProperties(Query query, List<Association> relationships) {
        Map<String, PersistentProperty> identities = new LinkedHashMap<>();
        Map<String, PersistentProperty> properties = new LinkedHashMap<>();
        for (Association relationship : relationships) {
            PersistentEntity associated = relationship.getAssociatedEntity();
            if (GraphEntities.isRelationshipEntity(associated)) {
                collectStepProperties(relationship, associated, identities, properties);
            }
        }
        if (!identities.isEmpty()) {
            query.column(stepIdentity(identities), EDGE + SEPARATOR + ID_COLUMN);
        }
        properties.forEach((name, property) -> query.column(property(EDGE, property), EDGE + SEPARATOR + name));
    }

    private static void collectStepProperties(Association relationship,
                                              PersistentEntity associated,
                                              Map<String, PersistentProperty> identities,
                                              Map<String, PersistentProperty> properties) {
        if (associated.getIdentity() != null) {
            identities.putIfAbsent(GraphEntities.relationshipType(relationship), associated.getIdentity());
        }
        if (associated.hasVersion()) {
            properties.putIfAbsent(GraphEntities.propertyName(associated.getVersion()), associated.getVersion());
        }
        for (PersistentProperty property : associated.getPersistentProperties()) {
            if (!(property instanceof Association)) {
                properties.putIfAbsent(GraphEntities.propertyName(property), property);
            }
        }
    }

    private static String stepIdentity(Map<String, PersistentProperty> identities) {
        Set<String> references = new LinkedHashSet<>();
        Set<DataType> types = new LinkedHashSet<>();
        for (PersistentProperty identity : identities.values()) {
            references.add(property(EDGE, identity));
            types.add(identity.getDataType());
        }
        if (references.size() == 1) {
            return references.iterator().next();
        }
        StringBuilder sb = new StringBuilder("CASE");
        identities.forEach((type, identity) -> {
            String reference = property(EDGE, identity);
            // The branches of a CASE have one type
            sb.append(" WHEN ").append(EDGE).append(IS_LABELED).append(identifier(type)).append(" THEN ")
                .append(types.size() == 1 ? reference : "TO_CHAR(" + reference + ")");
        });
        return sb.append(" END").toString();
    }

    private static String forward(String startVariable, String edgeVariable) {
        return "CASE WHEN " + startVariable + " IS SOURCE OF " + edgeVariable + " THEN 1 ELSE 0 END";
    }

    private QueryResult buildRelationshipsQuery(PathQueryDefinition definition, PersistentEntity entity, String types) {
        requireSupportedRelationships(definition);
        Direction direction = relationshipDirection(definition);
        // The rows read the source and destination of the edge from s and t, so an incoming edge binds them the other
        // way; the direction argument is not known here, so a bound direction asks the edge instead
        boolean incoming = direction == Direction.INCOMING && !definition.directionBound() && definition.result() == PathQueryDefinition.Result.ELEMENTS;
        String startVariable = incoming ? END : START;
        String endVariable = incoming ? START : END;
        Query query = new Query(entity);
        query.pattern = pathPattern(definition, direction, node(startVariable, entity), edge("r", types, ""), node(endVariable, definition.endNodeEntity()));
        endpoints(query, definition, startVariable, endVariable);
        if (definition.matchesEitherDirection() && shareLabel(entity, definition.endNodeEntity())) {
            // Both vertices can carry the labels of either end, so the edge is matched both ways round: the match in the
            // stored direction is kept. A label test that no vertex table can satisfy is an error (ORA-49043)
            query.and(definition.whenUndirected("(" + startVariable + " IS SOURCE OF r OR NOT (" + labeled(startVariable, definition.endNodeEntity())
                + AND + labeled(endVariable, entity) + "))"));
        }
        switch (definition.result()) {
            case COUNT -> query.select.add(COUNT_AS + alias(RESULT));
            case EXISTS -> query.select.add("1 AS " + alias(RESULT));
            default -> appendRelationshipColumns(query, definition, direction, incoming);
        }
        if (query.select.isEmpty() || definition.result() != PathQueryDefinition.Result.ELEMENTS) {
            query.ref(property(START, identity(entity)));
        }
        String text = query.render(false);
        if (definition.result() == PathQueryDefinition.Result.EXISTS) {
            text += buildLimitAndOffset(1, 0);
        }
        return QueryResult.of(text, List.of(text), query.bindings(), Map.of());
    }

    /**
     * Whether the vertex table of one entity carries the label that the other is matched by.
     */
    private static boolean shareLabel(PersistentEntity entity, PersistentEntity other) {
        return GraphEntities.labels(entity).contains(GraphEntities.primaryLabel(other))
            || GraphEntities.labels(other).contains(GraphEntities.primaryLabel(entity));
    }

    private static String labeled(String variable, PersistentEntity entity) {
        return variable + IS_LABELED + identifier(GraphEntities.primaryLabel(entity));
    }

    private static void requireSupportedRelationships(PathQueryDefinition definition) {
        if (definition.relationships().size() != 1) {
            throw new IllegalArgumentException("Relationship finders on Oracle property graphs need exactly one relationship type, for example findRelationshipsByFriends");
        }
        if (definition.relationshipEntity()) {
            throw new IllegalArgumentException("Relationship finders on Oracle property graphs return GraphRelationship, not the relationship entity ["
                + definition.relationships().get(0).getAssociatedEntity().getName() + "]");
        }
    }

    /**
     * An undirected relationship is matched in either direction once both of its ends are known, or between nodes of
     * different entities, whose labels tell the ends apart.
     */
    private static Direction relationshipDirection(PathQueryDefinition definition) {
        boolean bothEnds = definition.start() != null && definition.end() != null;
        if (definition.direction() == Direction.UNDIRECTED && !bothEnds && !definition.hasDifferentEndEntity()) {
            return Direction.OUTGOING;
        }
        return definition.direction();
    }

    private void appendRelationshipColumns(Query query, PathQueryDefinition definition, Direction direction, boolean incoming) {
        PersistentEntity entity = definition.entity();
        PersistentEntity endEntity = definition.endNodeEntity();
        query.entityColumns(START, incoming ? endEntity : entity);
        query.entityColumns(END, incoming ? entity : endEntity);
        PersistentEntity associated = definition.relationships().get(0).getAssociatedEntity();
        if (associated != null && GraphEntities.isRelationshipEntity(associated)) {
            query.edgeColumns("r", associated);
        }
        query.column(literal(GraphEntities.relationshipType(definition.relationships().get(0))), "r" + SEPARATOR + TYPE_COLUMN);
        if (direction == Direction.UNDIRECTED || definition.directionBound()) {
            // s is the first argument here, which may be either end of the edge
            query.column(forward(START, "r"), "r" + SEPARATOR + FORWARD_COLUMN);
        }
    }

    /**
     * Oracle searches paths up to a bounded quantifier only: the depth comes from {@code @PathLimit(n)} on the method
     * or from a {@code @PathLimit} argument, which the runtime renders in place of the token.
     */
    private static void requireMaxDepth(PathQueryDefinition definition) {
        if (!definition.maxDepthBound() && definition.maxDepth() <= 0) {
            throw new IllegalArgumentException("Oracle property graph path queries need a maximum depth: annotate the method with @PathLimit(n), or add an int parameter annotated with @PathLimit");
        }
    }

    private void endpoints(Query query, PathQueryDefinition definition, PersistentEntity entity) {
        endpoints(query, definition, START, END);
    }

    private void endpoints(Query query, PathQueryDefinition definition, String startVariable, String endVariable) {
        if (definition.start() != null) {
            PersistentProperty property = definition.endpointMatchProperty();
            query.and(property(startVariable, property) + " = ?");
            query.push(definition.start(), io.micronaut.data.model.PersistentPropertyPath.of(List.of(), property));
        }
        if (definition.end() != null) {
            PersistentProperty property = definition.endEndpointMatchProperty();
            query.and(property(endVariable, property) + " = ?");
            query.push(definition.end(), io.micronaut.data.model.PersistentPropertyPath.of(List.of(), property));
        }
    }

    /**
     * Renders the pattern of a path query, leaving the direction to the runtime when it is a method argument.
     */
    private static String pathPattern(PathQueryDefinition definition, Direction direction, String from, String edge, String to) {
        if (!definition.directionBound()) {
            return directed(from, edge, to, direction);
        }
        int quantifier = edge.indexOf(']') + 1;
        return from + " " + PathQueryDefinition.PATH_LEFT_TOKEN + edge.substring(0, quantifier) + PathQueryDefinition.PATH_RIGHT_TOKEN + edge.substring(quantifier) + " " + to;
    }

    private String node(String variable, PersistentEntity entity) {
        String label = identifier(GraphEntities.primaryLabel(entity));
        return "(" + variable + " IS " + label + ")";
    }

    private String edge(String variable, String types, String suffix) {
        if (types.isEmpty()) {
            return "[" + variable + "]" + suffix;
        }
        return "[" + variable + (variable.isEmpty() ? "" : " ") + "IS " + types + "]" + suffix;
    }

    private static String edgeTypes(List<Association> associations) {
        List<String> types = new ArrayList<>();
        for (Association association : associations) {
            String type = identifier(GraphEntities.relationshipType(association));
            if (!types.contains(type)) {
                types.add(type);
            }
        }
        return String.join("|", types);
    }

    private static String directed(String from, String edge, String to, Direction direction) {
        int quantifier = edge.indexOf(']') + 1;
        String rel = edge.substring(0, quantifier);
        String suffix = edge.substring(quantifier);
        return switch (direction) {
            case OUTGOING -> from + " -" + rel + "->" + suffix + " " + to;
            case INCOMING -> from + " <-" + rel + "-" + suffix + " " + to;
            case UNDIRECTED -> from + " -" + rel + "-" + suffix + " " + to;
        };
    }

    private static String property(String variable, PersistentProperty property) {
        return variable + "." + identifier(GraphEntities.propertyName(property));
    }

    /**
     * Quotes a label, relationship type or property name for SQL/PGQ, which uses double quotes
     * where Cypher uses backticks.
     *
     * @param name The name
     * @return The identifier
     */
    private static String identifier(String name) {
        if (GraphEntities.isPlainIdentifier(name)) {
            return name;
        }
        return "\"" + GraphEntities.requireName(name).replace("\"", "\"\"") + "\"";
    }

    /**
     * The name of the property graph, which is spliced into every statement and so must be a plain
     * identifier or a quoted one.
     *
     * @param name The name from the annotation
     * @return The name
     */
    private static String graphName(String name) {
        if (GraphEntities.isPlainIdentifier(name)) {
            return name;
        }
        throw new IllegalArgumentException("Property graph name [" + name + "] is not a plain identifier: a name needs a letter followed by letters, digits or underscores");
    }

    /**
     * The identifier property of an entity, which every Oracle property graph query needs: vertex
     * tables carry their key and the rows of a query are matched through it.
     *
     * @param entity The entity
     * @return The identity
     */
    private static PersistentProperty identity(PersistentEntity entity) {
        if (!entity.hasIdentity()) {
            throw new IllegalArgumentException("Entity [" + entity.getName() + "] has no identifier: an Oracle property graph node needs an @Id property");
        }
        return entity.getIdentity();
    }

    /**
     * A parameter of a query.
     *
     * @param parameter    The parameter
     * @param propertyPath The property the parameter is compared with
     */
    private record Parameter(BindingParameter parameter, io.micronaut.data.model.@Nullable PersistentPropertyPath propertyPath) {
    }

    /**
     * A query being built: its patterns, conditions, columns and parameters.
     */
    private final class Query {
        final PersistentEntity entity;
        final Map<String, String[]> patterns = new LinkedHashMap<>();
        final StringBuilder where = new StringBuilder();
        final List<String> select = new ArrayList<>();
        final Map<String, String> columns = new LinkedHashMap<>();
        /**
         * The parameters in the order of their placeholders in the text.
         */
        final List<Parameter> parameters = new ArrayList<>();
        /**
         * The SQL/PGQ conditions on the columns of the graph table, which can use subqueries.
         */
        final List<String> outer = new ArrayList<>();
        /**
         * The relationships of the root node that must be absent.
         */
        final List<Association> absent = new ArrayList<>();
        /**
         * The expressions the rows are sorted on, outside GRAPH_TABLE.
         */
        final List<String> orderExpressions = new ArrayList<>();
        /**
         * Starts the names of the columns added by {@link #ref(String)}, which differ between a query and its subqueries.
         */
        final String prefix;
        @Nullable String pattern;
        @Nullable String rowsPer;
        @Nullable String orderBy;

        Query(PersistentEntity entity) {
            this(entity, "c");
        }

        Query(PersistentEntity entity, String prefix) {
            this.entity = entity;
            this.prefix = prefix;
        }

        Query subquery(String subqueryPrefix) {
            return new Query(entity, subqueryPrefix);
        }

        /**
         * Takes the conditions and parameters of a filter that matched no relationship. The graph table renders its
         * conditions before its columns, so the parameters come before the ones of the columns.
         */
        void inline(Query filter) {
            where.append(filter.where);
            absent.addAll(filter.absent);
            parameters.addAll(0, filter.parameters);
        }

        /**
         * Keeps the nodes a filter with relationship patterns matches, so each node is returned once, however many of
         * its relationships match.
         */
        void semiJoin(Query filter) {
            filter.select.add(filter.rootId());
            absent.addAll(filter.absent);
            filter.absent.clear();
            outer.add(rootId() + " IN (" + filter.render(false) + ")");
            parameters.addAll(filter.parameters);
        }

        String rootId() {
            return ref(property(ROOT, identity(entity)));
        }

        /**
         * Keeps the nodes without the relationships tested for absence, which GRAPH_TABLE cannot test as it has no
         * subqueries.
         */
        private void appendAbsent() {
            for (Association association : absent) {
                Query relationship = subquery("r" + outer.size() + "_");
                relationship.resolveVariable(List.of(association));
                relationship.select.add(relationship.rootId());
                outer.add(rootId() + " NOT IN (" + relationship.render(false) + ")");
            }
            absent.clear();
        }

        void and(String condition) {
            if (!where.isEmpty()) {
                where.append(AND);
            }
            where.append(condition);
        }

        void push(BindingParameter parameter, io.micronaut.data.model.@Nullable PersistentPropertyPath propertyPath) {
            if (propertyPath != null) {
                GraphEntities.requireComparable(propertyPath);
            }
            parameters.add(new Parameter(parameter, propertyPath));
        }

        List<QueryParameterBinding> bindings() {
            List<QueryParameterBinding> bindings = new ArrayList<>(parameters.size());
            for (Parameter parameter : parameters) {
                int index = bindings.size();
                bindings.add(parameter.parameter().bind(BindingParameter.BindingContext.create()
                    .index(index)
                    .name("p" + index)
                    .incomingMethodParameterProperty(parameter.propertyPath())
                    .outgoingQueryParameterProperty(parameter.propertyPath())));
            }
            return bindings;
        }

        /**
         * Adds a column with an explicit alias.
         */
        void column(String expression, String name) {
            String quoted = alias(name);
            columns.put(quoted, expression);
        }

        /**
         * Adds the columns of a node: its properties, identifier and label.
         */
        void entityColumns(String variable, PersistentEntity nodeEntity) {
            PersistentProperty identity = nodeEntity.getIdentity();
            if (identity != null) {
                column(property(variable, identity), variable + SEPARATOR + ID_COLUMN);
                column(property(variable, identity), variable + SEPARATOR + GraphEntities.propertyName(identity));
            }
            column(literal(GraphEntities.primaryLabel(nodeEntity)), variable + SEPARATOR + LABEL_COLUMN);
            versionColumn(variable, nodeEntity);
            for (PersistentProperty property : nodeEntity.getPersistentProperties()) {
                if (property.getAnnotationMetadata().hasAnnotation(DynamicRelationships.class)) {
                    throw new UnsupportedOperationException("Dynamic relationships are not supported for Oracle property graphs: " + nodeEntity.getName());
                }
                if (property.getAnnotationMetadata().hasAnnotation(Labels.class)) {
                    // The labels of a vertex table come from the graph definition
                    throw new IllegalArgumentException("Dynamic labels are not supported by Oracle property graphs, entity ["
                        + nodeEntity.getName() + "] declares [" + property.getName() + "]");
                }
                if (property.getAnnotationMetadata().hasAnnotation(DynamicAttributes.class)) {
                    // Schemaless properties are stored in a JSON column, whose entries become properties of the node
                    column(property(variable, property), variable + SEPARATOR + DYNAMIC_ATTRIBUTES_COLUMN);
                    continue;
                }
                if (property instanceof Association) {
                    continue;
                }
                column(property(variable, property), variable + SEPARATOR + GraphEntities.propertyName(property));
            }
        }

        /**
         * Adds the columns of a relationship entity: its identifier and properties, which the edge table exposes.
         */
        void edgeColumns(String variable, PersistentEntity relationshipEntity) {
            PersistentProperty identity = relationshipEntity.getIdentity();
            if (identity != null) {
                column(property(variable, identity), variable + SEPARATOR + ID_COLUMN);
            }
            versionColumn(variable, relationshipEntity);
            for (PersistentProperty property : relationshipEntity.getPersistentProperties()) {
                if (!(property instanceof Association)) {
                    column(property(variable, property), variable + SEPARATOR + GraphEntities.propertyName(property));
                }
            }
        }

        /**
         * The persistent properties leave out the {@code @Version} property, which a read needs for the optimistic
         * locking of the next write.
         */
        private void versionColumn(String variable, PersistentEntity graphEntity) {
            if (graphEntity.hasVersion()) {
                PersistentProperty version = graphEntity.getVersion();
                column(property(variable, version), variable + SEPARATOR + GraphEntities.propertyName(version));
            }
        }

        /**
         * References a graph expression outside the pattern match. SQL/PGQ exposes it as a column of the graph table.
         */
        String ref(String expression) {
            for (Map.Entry<String, String> entry : columns.entrySet()) {
                if (entry.getValue().equals(expression)) {
                    return entry.getKey();
                }
            }
            String name = alias(prefix + columns.size());
            columns.put(name, expression);
            return name;
        }

        String render(boolean distinct) {
            StringBuilder sb = new StringBuilder("SELECT ");
            if (distinct) {
                sb.append("DISTINCT ");
            }
            appendAbsent();
            renderGraphTable(sb);
            if (!outer.isEmpty()) {
                sb.append(" WHERE ").append(String.join(AND, outer));
            }
            if (orderBy != null) {
                sb.append(" ORDER BY ").append(orderBy);
            }
            return sb.toString();
        }

        private void renderGraphTable(StringBuilder sb) {
            String match = pattern;
            if (match == null) {
                List<String> parts = new ArrayList<>();
                parts.add(node(ROOT, entity));
                for (String[] value : patterns.values()) {
                    parts.add(value[0]);
                }
                match = String.join(", ", parts);
            }
            sb.append(select.isEmpty() ? "*" : String.join(", ", select));
            sb.append(" FROM GRAPH_TABLE (").append(graph).append(" MATCH ").append(match);
            appendRowsAndWhere(sb);
            sb.append(" COLUMNS (");
            Iterator<Map.Entry<String, String>> iterator = columns.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<String, String> entry = iterator.next();
                sb.append(entry.getValue()).append(" AS ").append(entry.getKey());
                if (iterator.hasNext()) {
                    sb.append(", ");
                }
            }
            sb.append("))");
        }

        private void appendRowsAndWhere(StringBuilder sb) {
            if (!where.isEmpty()) {
                sb.append(" WHERE ").append(where);
            }
            if (rowsPer != null) {
                sb.append(' ').append(rowsPer);
            }
        }

        /**
         * Resolves a property path to a graph expression, adding relationship patterns for associations.
         */
        String resolve(io.micronaut.data.model.PersistentPropertyPath propertyPath) {
            String variable = resolveVariable(propertyPath.getAssociations());
            PersistentProperty property = propertyPath.getProperty();
            if (property instanceof Association association && !association.isEmbedded()) {
                // A criterion on an association itself compares the identifier of the associated entity, as the Cypher
                // builder does. For a relationship entity that is the edge, whose target node is compared through the
                // @TargetNode association, which is also what an entity without an identifier compares.
                PersistentEntity associated = association.getAssociatedEntity();
                List<Association> associations = new ArrayList<>(propertyPath.getAssociations());
                associations.add(association);
                if (associated.hasIdentity()) {
                    return resolve(io.micronaut.data.model.PersistentPropertyPath.of(associations, associated.getIdentity()));
                }
                Association targetNode = GraphEntities.findTargetNode(associated);
                if (targetNode != null) {
                    associations.add(targetNode);
                }
                return resolve(io.micronaut.data.model.PersistentPropertyPath.of(associations, identity(GraphEntities.targetNodeEntity(association))));
            }
            return property(variable, property);
        }

        /**
         * Adds the relationship patterns of a path of associations.
         *
         * @return The variable at the end of the path
         */
        String resolveVariable(List<Association> associations) {
            String variable = ROOT;
            String relationshipEntityNode = null;
            StringBuilder path = new StringBuilder();
            for (Association association : associations) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(association.getName());
                if (relationshipEntityNode != null && association.getAnnotationMetadata().hasStereotype(TargetNode.class)) {
                    variable = relationshipEntityNode;
                    relationshipEntityNode = null;
                    continue;
                }
                if (!GraphEntities.isRelationship(association)) {
                    throw new IllegalArgumentException("Association [" + association.getName() + "] is not a @Relationship and cannot be queried");
                }
                String from = variable;
                String[] match = patterns.computeIfAbsent(path.toString(), key -> newPattern(association, from));
                if (!match[2].isEmpty()) {
                    variable = match[2];
                    relationshipEntityNode = match[1];
                } else {
                    variable = match[1];
                }
            }
            return variable;
        }

        private String[] newPattern(Association association, String from) {
            int index = patterns.size();
            String nodeVariable = "a" + index;
            PersistentEntity target = GraphEntities.targetNodeEntity(association);
            boolean relationshipEntity = GraphEntities.isRelationshipEntity(association.getAssociatedEntity());
            String relVariable = relationshipEntity ? "ar" + index : "";
            String text = directed("(" + from + ")",
                edge(relVariable, identifier(GraphEntities.relationshipType(association)), ""),
                node(nodeVariable, target), GraphEntities.direction(association));
            return new String[] {text, nodeVariable, relVariable};
        }
    }

    /**
     * Renders expressions in the graph pattern scope.
     */
    private class ExpressionRenderer implements io.micronaut.data.model.jpa.criteria.impl.ExpressionVisitor, GraphExpressionVisitor {
        final Query query;
        final StringBuilder out;
        int depth;
        private io.micronaut.data.model.@Nullable PersistentPropertyPath bound;

        ExpressionRenderer(Query query, StringBuilder out) {
            this.query = query;
            this.out = out;
        }

        void appendExpression(Expression<?> expression) {
            appendExpression(expression, null);
        }

        void appendExpression(Expression<?> expression, io.micronaut.data.model.@Nullable PersistentPropertyPath boundProperty) {
            io.micronaut.data.model.PersistentPropertyPath previous = bound;
            bound = boundProperty;
            depth++;
            try {
                if (expression instanceof BindingParameter parameter) {
                    out.append('?');
                    query.push(parameter, boundProperty);
                } else if (expression instanceof IExpression<?> iExpression) {
                    iExpression.visitExpression(this);
                } else {
                    throw new IllegalStateException("Unsupported expression: " + expression);
                }
            } finally {
                depth--;
                bound = previous;
            }
        }

        @Override
        public void visit(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            out.append(query.resolve(persistentPropertyPath.getPropertyPath()));
        }

        @Override
        public void visit(PersistentEntityRoot<?> entityRoot) {
            out.append(property(ROOT, identity(query.entity)));
        }

        @Override
        public void visit(PersistentEntitySubquery<?> subquery) {
            throw new UnsupportedOperationException("Subqueries are not supported for Oracle property graphs");
        }

        @Override
        public void visit(LiteralExpression<?> literalExpression) {
            out.append(literal(literalExpression.getValue()));
        }

        @Override
        public void visit(UnaryExpression<?> unaryExpression) {
            String function = switch (unaryExpression.getType()) {
                case AVG -> "AVG";
                case SUM -> "SUM";
                case MAX -> "MAX";
                case MIN -> "MIN";
                case UPPER -> "UPPER";
                case LOWER -> "LOWER";
                case LENGTH -> "LENGTH";
                case COUNT -> "COUNT";
                case COUNT_DISTINCT -> "COUNT";
            };
            out.append(function).append('(');
            if (unaryExpression.getType() == io.micronaut.data.model.jpa.criteria.impl.expression.UnaryExpressionType.COUNT_DISTINCT) {
                out.append("DISTINCT ");
            }
            appendExpression(unaryExpression.getExpression(), bound);
            out.append(')');
        }

        @Override
        public void visit(BinaryExpression<?> binaryExpression) {
            out.append('(');
            appendExpression(binaryExpression.getLeft(), bound);
            out.append(switch (binaryExpression.getType()) {
                case SUM -> " + ";
                case CONCAT -> " || ";
                case PROD -> " * ";
                case QUOT -> " / ";
                case DIFF -> " - ";
                default -> throw new UnsupportedOperationException("Unsupported binary expression: " + binaryExpression.getType());
            });
            appendExpression(binaryExpression.getRight(), bound);
            out.append(')');
        }

        @Override
        public void visit(DynamicPropertyExpression<?, ?> expression) {
            // Schemaless properties live in the JSON column of the vertex table
            PersistentProperty attributes = null;
            for (PersistentProperty property : query.entity.getPersistentProperties()) {
                if (property.getAnnotationMetadata().hasAnnotation(DynamicAttributes.class)) {
                    if (attributes != null) {
                        throw new IllegalArgumentException("Entity [" + query.entity.getName() + "] has more than one @DynamicAttributes property: ["
                            + attributes.getName() + "] and [" + property.getName() + "]");
                    }
                    attributes = property;
                }
            }
            if (attributes == null) {
                throw new IllegalArgumentException("Entity [" + query.entity.getName() + "] has no @DynamicAttributes property to read [" + expression.getName() + "] from");
            }
            out.append("JSON_VALUE(").append(property(ROOT, attributes)).append(", ").append(jsonPath(expression.getName()))
                .append(jsonReturning(expression.getJavaType())).append(')');
        }

        @Override
        public void visit(IdExpression<?, ?> idExpression) {
            out.append(property(ROOT, identity(query.entity)));
        }

        @Override
        public void visit(FunctionExpression<?> functionExpression) {
            out.append(functionName(functionExpression.getName())).append('(');
            Iterator<Expression<?>> iterator = functionExpression.getExpressions().iterator();
            while (iterator.hasNext()) {
                appendExpression(iterator.next(), bound);
                if (iterator.hasNext()) {
                    out.append(", ");
                }
            }
            out.append(')');
        }

        @Override
        public void visit(IParameterExpression<?> parameterExpression) {
            out.append('?');
            query.push(parameterExpression, bound);
        }

        @Override
        public void visit(SubqueryExpression<?> subqueryExpression) {
            throw new UnsupportedOperationException("Subqueries are not supported for Oracle property graphs");
        }

        @Override
        public void visit(CastExpression<?> castExpression) {
            out.append("CAST(");
            appendExpression(castExpression.getExpression(), bound);
            out.append(" AS ").append(castType(castExpression.getExpressionType())).append(')');
        }

        @Override
        public void visit(CurrentTemporalExpression<?> currentTemporalExpression) {
            out.append(switch (currentTemporalExpression.getType()) {
                case DATE -> "CURRENT_DATE";
                case TIME, TIMESTAMP -> "CURRENT_TIMESTAMP";
            });
        }

        io.micronaut.data.model.@Nullable PersistentPropertyPath propertyPathOf(@Nullable Expression<?> expression) {
            if (expression instanceof io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> path) {
                return path.getPropertyPath();
            }
            if (expression instanceof UnaryExpression<?> unary) {
                return propertyPathOf(unary.getExpression());
            }
            return null;
        }
    }

    /**
     * Renders predicates.
     */
    private final class PredicateRenderer extends ExpressionRenderer implements AdvancedPredicateVisitor<io.micronaut.data.model.PersistentPropertyPath>, GraphPredicateVisitor {
        private boolean negated;
        /**
         * Counts the OR and NOT around a condition, which then need not hold for every result.
         */
        private int alternatives;

        PredicateRenderer(Query query, StringBuilder out) {
            super(query, out);
        }

        @Override
        public void visit(RelatedPredicate<?, ?> predicate) {
            throw new UnsupportedOperationException("Relationship criteria are not supported for Oracle property graphs: use a finder on the relationship property");
        }

        @Override
        public io.micronaut.data.model.PersistentPropertyPath getRequiredProperty(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            return persistentPropertyPath.getPropertyPath();
        }

        private void visitBoolean(IExpression<Boolean> expression) {
            if (expression instanceof IPredicate predicate) {
                predicate.visitPredicate(this);
            } else {
                visitIsTrue(expression);
            }
        }

        /**
         * Leaves out the conditions tested outside GRAPH_TABLE, which render nothing, and the junction if all are.
         */
        private void junction(Collection<? extends IExpression<Boolean>> predicates, String operator, String empty) {
            if (predicates.isEmpty()) {
                out.append(empty);
                return;
            }
            int start = out.length();
            out.append('(');
            int first = out.length();
            for (IExpression<Boolean> predicate : predicates) {
                int before = out.length();
                if (before > first) {
                    out.append(operator);
                }
                int mark = out.length();
                visitBoolean(predicate);
                if (out.length() == mark) {
                    out.setLength(before);
                }
            }
            if (out.length() == first) {
                out.setLength(start);
            } else {
                out.append(')');
            }
        }

        @Override
        public void visit(ConjunctionPredicate conjunction) {
            junction(conjunction.getPredicates(), AND, "1 = 1");
        }

        @Override
        public void visit(DisjunctionPredicate disjunction) {
            alternatives++;
            junction(disjunction.getPredicates(), " OR ", "1 = 0");
            alternatives--;
        }

        @Override
        public void visit(NegatedPredicate negate) {
            int start = out.length();
            out.append("NOT (");
            int mark = out.length();
            // A negated test is still a condition every result meets, a negated junction is not
            IExpression<Boolean> inner = negate.getNegated();
            boolean junction = inner instanceof ConjunctionPredicate || inner instanceof DisjunctionPredicate || inner instanceof NegatedPredicate;
            negated = !negated;
            if (junction) {
                alternatives++;
            }
            visitBoolean(inner);
            if (junction) {
                alternatives--;
            }
            negated = !negated;
            if (out.length() == mark) {
                out.setLength(start);
            } else {
                out.append(')');
            }
        }

        @Override
        public void visit(InPredicate<?> inPredicate) {
            visitIn(inPredicate.getExpression(), inPredicate.getValues(), false);
        }

        @Override
        public void visitIn(Expression<?> expression, Collection<?> values, boolean negated) {
            if (values.isEmpty()) {
                // IN () is not SQL: nothing is in an empty list
                out.append(negated ? "1 = 1" : "1 = 0");
                return;
            }
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(expression);
            appendExpression(expression);
            out.append(negated ? " NOT IN (" : " IN (");
            Iterator<?> iterator = values.iterator();
            while (iterator.hasNext()) {
                Object value = iterator.next();
                if (value instanceof Expression<?> e) {
                    appendExpression(e, path);
                } else {
                    out.append(literal(value));
                }
                if (iterator.hasNext()) {
                    out.append(", ");
                }
            }
            out.append(')');
        }

        private void comparison(Expression<?> left, String operator, Expression<?> right, boolean ignoreCase) {
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(left);
            if (path == null) {
                path = propertyPathOf(right);
            }
            if (ignoreCase) {
                out.append(LOWER);
                appendExpression(left, path);
                out.append(')').append(operator).append(LOWER);
                appendExpression(right, path);
                out.append(')');
            } else {
                appendExpression(left, path);
                out.append(operator);
                appendExpression(right, path);
            }
        }

        /**
         * Matches the start, end or middle of a string. The value is a string rather than a pattern, as it is for the
         * STARTS WITH, ENDS WITH and CONTAINS of Cypher, so its wildcards and escape character are escaped.
         */
        private void like(Expression<?> left, Expression<?> right, boolean ignoreCase, String prefix, String suffix) {
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(left);
            if (ignoreCase) {
                out.append(LOWER);
            }
            appendExpression(left, path);
            if (ignoreCase) {
                out.append(')');
            }
            out.append(" LIKE ").append(prefix);
            if (ignoreCase) {
                out.append(LOWER);
            }
            out.append("REPLACE(REPLACE(REPLACE(");
            appendExpression(right, path);
            out.append(", '").append(ESCAPE).append("', '").append(ESCAPE).append(ESCAPE).append("'), '%', '")
                .append(ESCAPE).append("%'), '_', '").append(ESCAPE).append("_')");
            if (ignoreCase) {
                out.append(')');
            }
            out.append(suffix).append(" ESCAPE '").append(ESCAPE).append('\'');
        }

        @Override
        public void visitIdEquals(Expression<?> expression) {
            PersistentProperty identity = identity(query.entity);
            out.append(property(ROOT, identity)).append(" = ");
            appendExpression(expression, io.micronaut.data.model.PersistentPropertyPath.of(List.of(), identity));
        }

        @Override
        public void visitEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            comparison(leftExpression, " = ", rightExpression, ignoreCase);
        }

        @Override
        public void visitNotEquals(Expression<?> leftExpression, Expression<?> rightExpression, boolean ignoreCase) {
            comparison(leftExpression, " <> ", rightExpression, ignoreCase);
        }

        @Override
        public void visitGreaterThan(Expression<?> leftExpression, Expression<?> rightExpression) {
            comparison(leftExpression, " > ", rightExpression, false);
        }

        @Override
        public void visitGreaterThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
            comparison(leftExpression, " >= ", rightExpression, false);
        }

        @Override
        public void visitLessThan(Expression<?> leftExpression, Expression<?> rightExpression) {
            comparison(leftExpression, " < ", rightExpression, false);
        }

        @Override
        public void visitLessThanOrEquals(Expression<?> leftExpression, Expression<?> rightExpression) {
            comparison(leftExpression, " <= ", rightExpression, false);
        }

        @Override
        public void visitStartsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            like(leftExpression, expression, ignoreCase, "", " || '%'");
        }

        @Override
        public void visitEndsWith(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            like(leftExpression, expression, ignoreCase, "'%' || ", "");
        }

        @Override
        public void visitContains(Expression<?> leftExpression, Expression<?> expression, boolean ignoreCase) {
            like(leftExpression, expression, ignoreCase, "'%' || ", " || '%'");
        }

        @Override
        public void visitRegexp(Expression<?> leftExpression, Expression<?> expression) {
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(leftExpression);
            out.append("REGEXP_LIKE(");
            appendExpression(leftExpression, path);
            out.append(", ");
            appendExpression(expression, path);
            out.append(')');
        }

        @Override
        public void visitInBetween(Expression<?> value, Expression<?> from, Expression<?> to, boolean negated) {
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(value);
            if (path == null) {
                path = propertyPathOf(from);
            }
            if (path == null) {
                path = propertyPathOf(to);
            }
            // The value is rendered once, so a parameter is bound once
            if (negated) {
                out.append("NOT ");
            }
            out.append('(');
            appendExpression(value, path);
            out.append(" BETWEEN ");
            appendExpression(from, path);
            out.append(AND);
            appendExpression(to, path);
            out.append(')');
        }

        /**
         * A relationship is matched by a required pattern, so its identifier is never null and a test for its absence
         * could never match in GRAPH_TABLE, which has no subqueries. SQL/PGQ tests the absence of a relationship of the
         * root node outside GRAPH_TABLE, when the test is a condition every result meets.
         *
         * @return Whether the test was added outside GRAPH_TABLE, so nothing is rendered in the pattern scope
         */
        private boolean absentRelationship(Expression<?> expression, boolean absent) {
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(expression);
            if (!absent || path == null) {
                return false;
            }
            PersistentProperty property = path.getProperty();
            List<Association> associations = new ArrayList<>(path.getAssociations());
            if (property instanceof Association target && !target.isEmbedded()) {
                associations.add(target);
            } else {
                PersistentProperty ownerIdentity = property.getOwner().getIdentity();
                boolean identifier = !associations.isEmpty() && ownerIdentity != null && ownerIdentity.getName().equals(property.getName());
                if (!identifier) {
                    return false;
                }
            }
            if (associations.size() > 1 || alternatives > 0) {
                throw new UnsupportedOperationException("Testing that a relationship is absent is only supported for Oracle property graphs on a relationship of the queried node, in a condition every result meets, not inside OR or NOT: " + path.getPath());
            }
            query.absent.add(associations.get(0));
            return true;
        }

        @Override
        public void visitIsNull(Expression<?> expression) {
            if (absentRelationship(expression, !negated)) {
                return;
            }
            appendExpression(expression);
            out.append(" IS NULL");
        }

        @Override
        public void visitIsNotNull(Expression<?> expression) {
            if (absentRelationship(expression, negated)) {
                return;
            }
            appendExpression(expression);
            out.append(" IS NOT NULL");
        }

        @Override
        public void visitIsTrue(Expression<?> expression) {
            appendExpression(expression);
            out.append(booleanTest(expression, true));
        }

        @Override
        public void visitIsFalse(Expression<?> expression) {
            appendExpression(expression);
            out.append(booleanTest(expression, false));
        }

        /**
         * Schema generation stores a boolean property as NUMBER(1), which Micronaut Data JDBC compares with 1 and 0 on
         * an Oracle database of an unknown version. A schemaless property is read from JSON as a BOOLEAN.
         */
        private static String booleanTest(Expression<?> expression, boolean value) {
            if (expression instanceof DynamicPropertyExpression<?, ?>) {
                return value ? " = TRUE" : " = FALSE";
            }
            return value ? " = 1" : " = 0";
        }

        @Override
        public void visitIsEmpty(Expression<?> expression) {
            if (absentRelationship(expression, !negated)) {
                return;
            }
            appendExpression(expression);
            out.append(" IS NULL");
        }

        @Override
        public void visitIsNotEmpty(Expression<?> expression) {
            if (absentRelationship(expression, negated)) {
                return;
            }
            appendExpression(expression);
            out.append(" IS NOT NULL");
        }

        @Override
        public void visit(LikePredicate likePredicate) {
            io.micronaut.data.model.PersistentPropertyPath path = propertyPathOf(likePredicate.getExpression());
            boolean ignoreCase = likePredicate.isCaseInsensitive();
            if (likePredicate.isNegated()) {
                out.append("NOT (");
            }
            if (ignoreCase) {
                out.append(LOWER);
            }
            appendExpression(likePredicate.getExpression(), path);
            out.append(ignoreCase ? ") LIKE " + LOWER : " LIKE ");
            appendExpression(likePredicate.getPattern(), path);
            if (ignoreCase) {
                out.append(')');
            }
            Expression<Character> escapeChar = likePredicate.getEscapeChar();
            if (escapeChar != null) {
                out.append(" ESCAPE ");
                appendExpression(escapeChar);
            }
            if (likePredicate.isNegated()) {
                out.append(')');
            }
        }

        @Override
        public void visit(ExistsSubqueryPredicate existsSubqueryPredicate) {
            throw new UnsupportedOperationException("Subqueries are not supported for Oracle property graphs");
        }
    }

    /**
     * Renders the selected columns.
     */
    private final class SelectionRenderer implements SelectionVisitor, GraphExpressionVisitor {
        final Query query;
        boolean entity;
        boolean literal;
        private @Nullable String alias;

        SelectionRenderer(Query query) {
            this.query = query;
        }

        private void item(Expression<?> expression, String defaultAlias, @Nullable String aggregate) {
            StringBuilder graphExpression = new StringBuilder();
            new ExpressionRenderer(query, graphExpression).appendExpression(expression);
            String ref = query.ref(graphExpression.toString());
            String name = alias(alias != null ? alias : defaultAlias);
            query.select.add((aggregate == null ? ref : aggregate.replace("{}", ref)) + " AS " + name);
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
            for (Selection<?> selection : compoundSelection.getCompoundSelectionItems()) {
                ((ISelection<?>) selection).visitSelection(this);
            }
        }

        @Override
        public void visit(PersistentEntityRoot<?> entityRoot) {
            entity = true;
        }

        @Override
        public void visit(io.micronaut.data.model.jpa.criteria.PersistentPropertyPath<?> persistentPropertyPath) {
            item(persistentPropertyPath, persistentPropertyPath.getProperty().getName(), null);
        }

        @Override
        public void visit(PersistentEntitySubquery<?> subquery) {
            throw new UnsupportedOperationException("Subqueries are not supported for Oracle property graphs");
        }

        @Override
        public void visit(LiteralExpression<?> literalExpression) {
            literal = true;
            query.ref(property(ROOT, identity(query.entity)));
            query.select.add(literal(literalExpression.getValue()) + " AS " + alias(alias != null ? alias : RESULT));
        }

        @Override
        public void visit(UnaryExpression<?> unaryExpression) {
            Expression<?> expression = unaryExpression.getExpression();
            if (expression instanceof PersistentEntityRoot<?>) {
                String id = query.ref(property(ROOT, identity(query.entity)));
                boolean distinct = unaryExpression.getType() == io.micronaut.data.model.jpa.criteria.impl.expression.UnaryExpressionType.COUNT_DISTINCT
                    || !query.patterns.isEmpty();
                query.select.add((distinct ? "COUNT(DISTINCT " + id + ")" : "COUNT(*)") + " AS " + alias(alias != null ? alias : RESULT));
                return;
            }
            String aggregate = switch (unaryExpression.getType()) {
                case AVG -> "AVG({})";
                case SUM -> "SUM({})";
                case MAX -> "MAX({})";
                case MIN -> "MIN({})";
                case COUNT -> "COUNT({})";
                case COUNT_DISTINCT -> "COUNT(DISTINCT {})";
                case UPPER -> "UPPER({})";
                case LOWER -> "LOWER({})";
                case LENGTH -> "LENGTH({})";
            };
            item(expression, RESULT, aggregate);
        }

        @Override
        public void visit(BinaryExpression<?> binaryExpression) {
            item(binaryExpression, RESULT, null);
        }

        @Override
        public void visit(IdExpression<?, ?> idExpression) {
            String ref = query.ref(property(ROOT, identity(query.entity)));
            query.select.add(ref + " AS " + alias(alias != null ? alias : identity(query.entity).getName()));
        }

        @Override
        public void visit(FunctionExpression<?> functionExpression) {
            item(functionExpression, RESULT, null);
        }

        @Override
        public void visit(DynamicPropertyExpression<?, ?> expression) {
            // A column with the separator in its name is read as a property of a graph element
            item(expression, expression.getName().replaceAll(SEPARATOR + "+", "_"), null);
        }

        @Override
        public void visit(CastExpression<?> castExpression) {
            item(castExpression, RESULT, null);
        }

        @Override
        public void visit(CurrentTemporalExpression<?> currentTemporalExpression) {
            item(currentTemporalExpression, RESULT, null);
        }
    }
    private record VertexInsert(PersistentEntity persistentEntity, boolean returning) implements InsertQueryDefinition {
    }

    /**
     * A write of the vertex table that keeps the criteria of the write it replaces.
     */
    private interface VertexWrite extends BaseQueryDefinition {

        BaseQueryDefinition definition();

        @Override
        default @Nullable Predicate predicate() {
            return definition().predicate();
        }

        @Override
        default Collection<JoinPath> getJoinPaths() {
            return definition().getJoinPaths();
        }

        @Override
        default Optional<JoinPath> getJoinPath(String path) {
            return definition().getJoinPath(path);
        }

        @Override
        default int limit() {
            return definition().limit();
        }

        @Override
        default int offset() {
            return definition().offset();
        }
    }

    private record VertexUpdate(UpdateQueryDefinition definition,
                                PersistentEntity persistentEntity,
                                Map<String, Object> propertiesToUpdate,
                                boolean isGeneratedEntityUpdate) implements GeneratedEntityUpdateQueryDefinition, VertexWrite {

        @Override
        public @Nullable Selection<?> returningSelection() {
            return definition.returningSelection();
        }
    }

    private record VertexDelete(DeleteQueryDefinition definition, PersistentEntity persistentEntity) implements DeleteQueryDefinition, VertexWrite {

        @Override
        public @Nullable Selection<?> returningSelection() {
            return definition.returningSelection();
        }
    }
}
