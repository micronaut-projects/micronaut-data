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
import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.annotation.Labels;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.GraphIndex;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.Sort;
import io.micronaut.data.model.query.JoinPath;
import io.micronaut.data.model.query.builder.QueryParameterBinding;
import io.micronaut.data.model.query.builder.QueryResult;
import io.micronaut.data.model.query.builder.QueryOutParameterBinding;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Builds the openCypher subset of Apache AGE.
 *
 * <ul>
 *     <li>A node has exactly one label.</li>
 *     <li>Identifiers assigned by the database are graph ids, read with {@code id()}.</li>
 *     <li>There is no {@code shortestPath()}: shortest paths are the shortest of all paths up to the
 *     maximum depth, which every path query therefore needs.</li>
 * </ul>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@Introspected
public class AgeCypherQueryBuilder extends CypherQueryBuilder {

    private static final String MATCH = " MATCH ";
    private static final String ALL_SHORTEST_PATH = "q";

    // Every query is wrapped in the SQL statement that runs it, so nothing is parsed at runtime

    @Override
    public String finishQuery(String query) {
        return AgeStatements.wrap(query);
    }

    /**
     * {@inheritDoc} agtype has no temporal types and AGE no temporal functions: temporal values are stored as
     * their ISO-8601 strings, so their literals are strings too.
     */
    @Override
    protected String asLiteral(@Nullable Object value) {
        if (value instanceof Temporal || value instanceof TemporalAmount) {
            return super.asLiteral(value.toString());
        }
        return super.asLiteral(value);
    }

    @Override
    public QueryResult buildSelect(AnnotationMetadata annotationMetadata, SelectQueryDefinition definition) {
        return wrap(super.buildSelect(annotationMetadata, definition));
    }

    @Override
    public QueryResult buildUpdate(AnnotationMetadata annotationMetadata, UpdateQueryDefinition definition) {
        return wrap(super.buildUpdate(annotationMetadata, definition));
    }

    @Override
    public QueryResult buildDelete(AnnotationMetadata annotationMetadata, DeleteQueryDefinition definition) {
        return wrap(super.buildDelete(annotationMetadata, definition));
    }

    @Override
    public QueryResult buildPathQuery(PathQueryDefinition definition) {
        return wrap(super.buildPathQuery(definition));
    }

    @Override
    public String buildFindByIdQuery(PersistentEntity entity) {
        return AgeStatements.wrap(super.buildFindByIdQuery(entity));
    }

    @Override
    public @Nullable String buildFindExistingIdsQuery(PersistentEntity entity) {
        String query = super.buildFindExistingIdsQuery(entity);
        return query == null ? null : AgeStatements.wrap(query);
    }

    @Override
    public String buildFindAllQuery(PersistentEntity entity) {
        return AgeStatements.wrap(super.buildFindAllQuery(entity));
    }

    @Override
    public String buildCountAllQuery(PersistentEntity entity) {
        return AgeStatements.wrap(super.buildCountAllQuery(entity));
    }

    @Override
    public String buildWriteNodeQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent) {
        return AgeStatements.wrap(super.buildWriteNodeQuery(entity, propertyNames, idPresent));
    }

    @Override
    public String buildInsertNodeQuery(PersistentEntity entity, List<String> propertyNames) {
        return AgeStatements.wrap(super.buildInsertNodeQuery(entity, propertyNames));
    }

    @Override
    public String buildDeleteByIdQuery(PersistentEntity entity) {
        return AgeStatements.wrap(super.buildDeleteByIdQuery(entity));
    }

    @Override
    public @Nullable String buildDeleteByIdsQuery(PersistentEntity entity) {
        String query = super.buildDeleteByIdsQuery(entity);
        return query == null ? null : AgeStatements.wrap(query);
    }

    /**
     * Builds the SQL that creates the vertex label table of each indexed label when it does not exist yet, then a
     * PostgreSQL expression index on the indexed properties of the table, unique for unique indexes. The statements
     * reference the graph with {@link AgeStatements#GRAPH_TOKEN}. Another instance that starts at the same time can
     * create a label or index after the check for it, so a failure is tolerated when the label or index exists afterwards.
     *
     * @param entity The entity
     * @return The statements
     */
    @Override
    public List<String> buildCreateIndexStatements(PersistentEntity entity) {
        List<GraphIndex> indexes = GraphIndex.of(entity);
        if (indexes.isEmpty()) {
            return List.of();
        }
        String label = indexes.get(0).label();
        String labelLiteral = sqlLiteral(label);
        List<String> statements = new ArrayList<>();
        String labelExists = "SELECT 1 FROM ag_catalog.ag_label l JOIN ag_catalog.ag_graph g ON l.graph = g.graphid"
            + " WHERE g.name = '" + AgeStatements.GRAPH_TOKEN + "' AND l.name = " + labelLiteral;
        statements.add(doBlock("BEGIN IF NOT EXISTS (" + labelExists + ") THEN "
            + unlessCreatedMeanwhile("PERFORM ag_catalog.create_vlabel('" + AgeStatements.GRAPH_TOKEN + "', " + labelLiteral + ")", labelExists)
            + " END IF; END"));
        for (GraphIndex index : indexes) {
            String indexExists = "SELECT 1 FROM pg_catalog.pg_indexes WHERE schemaname = '" + AgeStatements.GRAPH_TOKEN + "' AND indexname = " + sqlLiteral(index.name());
            StringBuilder sql = new StringBuilder("CREATE ");
            if (index.unique()) {
                sql.append("UNIQUE ");
            }
            sql.append("INDEX IF NOT EXISTS ").append(sqlIdentifier(index.name()))
                .append(" ON ").append(sqlIdentifier(AgeStatements.GRAPH_TOKEN)).append('.').append(sqlIdentifier(index.label())).append(" (");
            for (int i = 0; i < index.properties().size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                String key = "\"" + index.properties().get(i).replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
                sql.append("ag_catalog.agtype_access_operator(properties, ").append(sqlLiteral(key)).append("::agtype)");
            }
            statements.add(doBlock("BEGIN " + unlessCreatedMeanwhile(sql.append(')').toString(), indexExists) + " END"));
        }
        return statements;
    }

    /**
     * An anonymous block, dollar quoted with a tag that its body does not contain: the names of labels and indexes
     * are quoted for SQL, but a dollar quote ends at its tag wherever the tag appears.
     */
    private static String doBlock(String body) {
        String tag = "$do$";
        for (int i = 1; body.contains(tag); i++) {
            tag = "$do" + i + "$";
        }
        return "DO " + tag + " " + body + " " + tag;
    }

    private static String unlessCreatedMeanwhile(String statement, String exists) {
        return "BEGIN " + statement + "; EXCEPTION WHEN OTHERS THEN IF NOT EXISTS (" + exists + ") THEN RAISE; END IF; END;";
    }

    private static String sqlLiteral(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static String sqlIdentifier(String value) {
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    /**
     * Apache AGE 1.5 only sets the properties of the first node an {@code UNWIND} merges, so nodes with assigned
     * identifiers are written one at a time.
     *
     * @return False
     */
    @Override
    protected String caseInsensitiveLikeFlags() {
        // PostgreSQL rejects the u flag. AGE compares with the C collation, so only ASCII letters match either case
        return "(?si)";
    }

    /**
     * PostgreSQL has no atomic groups, and its regular expressions do not backtrack.
     *
     * @param pattern The pattern
     * @param escape  The escape character
     * @return The regular expression
     */
    @Override
    protected String likeRegex(String pattern, char escape) {
        return LikePatternConverter.toPosixRegex(pattern, escape);
    }

    @Override
    protected String likePatternConverter() {
        return PosixLikePatternConverter.class.getName();
    }

    @Override
    public boolean supportsBatchedMerge() {
        return false;
    }

    @Override
    public String buildWriteNodesQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent, boolean versioned) {
        return AgeStatements.wrap(super.buildWriteNodesQuery(entity, propertyNames, idPresent, versioned));
    }

    /**
     * Apache AGE cannot set properties from a map, so each property is set from the map of the row.
     *
     * @param query         The query
     * @param row           The variable of the row
     * @param propertyNames The stored names of the properties every node of the batch writes
     */
    @Override
    protected void appendBatchProperties(StringBuilder query, String row, List<String> propertyNames) {
        appendBatchProperties(query, ROOT, row, propertyNames);
    }

    @Override
    protected void appendBatchProperties(StringBuilder query, String variable, String row, List<String> propertyNames) {
        for (int i = 0; i < propertyNames.size(); i++) {
            String name = GraphEntities.escapeName(propertyNames.get(i));
            query.append(i == 0 ? " SET " : ", ").append(variable).append('.').append(name)
                .append(" = ").append(row).append('.').append(ROW_PROPERTIES).append('.').append(name);
        }
    }

    /**
     * Builds the batched link write of Apache AGE, which does not merge a relationship for every row of an
     * {@code UNWIND}: the relationship of each row is created when it does not exist, or matched and updated.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties every row writes
     * @param relationshipIdentity The identity of the relationship entity, or null if none
     * @return The query
     */
    @Override
    public String buildLinksQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                  List<String> propertyNames, @Nullable PersistentProperty relationshipIdentity) {
        String row = "row";
        StringBuilder nodes = new StringBuilder("UNWIND $").append(ROWS_PARAMETER).append(" AS ").append(row).append(' ');
        appendLinkNodes(nodes, owner, target, row);
        String type = ":" + GraphEntities.escapeName(GraphEntities.relationshipType(association));
        Direction direction = GraphEntities.direction(association);
        // AGE creates directed relationships only: an undirected one is matched in either direction and created as
        // outgoing from the node that saves it
        Direction createDirection = direction == Direction.UNDIRECTED ? Direction.OUTGOING : direction;
        String id = RETURN + row + "." + ROW_POSITION + " AS " + ROW_POSITION + ", "
            + (relationshipIdentity != null ? identityExpression(relationshipIdentity, PATH_RELATIONSHIP) : "null") + " AS " + ID_PARAMETER;
        StringBuilder query = new StringBuilder(nodes)
            .append(" OPTIONAL MATCH ").append(directed("(a)", "[existing" + type + "]", "(b)", direction))
            .append(WITH).append(row).append(", a, b, existing WHERE existing IS NULL CREATE ")
            .append(directed("(a)", "[" + PATH_RELATIONSHIP + type + "]", "(b)", createDirection));
        appendBatchProperties(query, PATH_RELATIONSHIP, row, propertyNames);
        query.append(id).append(" UNION ").append(nodes).append(MATCH)
            .append(directed("(a)", "[" + PATH_RELATIONSHIP + type + "]", "(b)", direction));
        appendBatchProperties(query, PATH_RELATIONSHIP, row, propertyNames);
        return AgeStatements.wrap(query.append(id).toString());
    }

    @Override
    public String buildUpdateVersionedNodeQuery(PersistentEntity entity, List<String> propertyNames) {
        return AgeStatements.wrap(super.buildUpdateVersionedNodeQuery(entity, propertyNames));
    }

    @Override
    public String buildDeleteVersionedNodeQuery(PersistentEntity entity) {
        return AgeStatements.wrap(super.buildDeleteVersionedNodeQuery(entity));
    }

    @Override
    public String buildDeleteAllQuery(PersistentEntity entity) {
        return AgeStatements.wrap(super.buildDeleteAllQuery(entity));
    }

    @Override
    public String buildLinkQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                 List<String> propertyNames, @Nullable PersistentProperty relationshipIdentity) {
        if (propertyNames.isEmpty()) {
            return AgeStatements.wrap(super.buildLinkQuery(association, owner, target, propertyNames, relationshipIdentity));
        }
        // AGE does not store a SET on a relationship that the MERGE before it created, so the relationship is either
        // created with its properties or matched and updated
        String nodes = "MATCH (a" + labelExpression(owner) + "), (b" + labelExpression(target) + ") WHERE "
            + identityExpression(owner.getIdentity(), "a") + " = $" + LINK_FROM_PARAMETER + " AND "
            + identityExpression(target.getIdentity(), "b") + " = $" + LINK_TO_PARAMETER;
        String type = ":" + GraphEntities.escapeName(GraphEntities.relationshipType(association));
        Direction direction = GraphEntities.direction(association);
        // AGE creates directed relationships only: an undirected one is matched in either direction, so saving it from
        // either end finds it, and created as outgoing from the node that saves it
        Direction createDirection = direction == Direction.UNDIRECTED ? Direction.OUTGOING : direction;
        String id = RETURN + (relationshipIdentity != null ? identityExpression(relationshipIdentity, PATH_RELATIONSHIP) : "null")
            + " AS " + ID_PARAMETER;
        StringBuilder query = new StringBuilder(nodes)
            .append(" OPTIONAL MATCH ").append(directed("(a)", "[existing" + type + "]", "(b)", direction))
            .append(" WITH a, b, existing WHERE existing IS NULL CREATE ")
            .append(directed("(a)", "[" + PATH_RELATIONSHIP + type + "]", "(b)", createDirection));
        appendSetProperties(query, PATH_RELATIONSHIP, propertyNames);
        query.append(id).append(" UNION ").append(nodes).append(MATCH)
            .append(directed("(a)", "[" + PATH_RELATIONSHIP + type + "]", "(b)", direction));
        appendSetProperties(query, PATH_RELATIONSHIP, propertyNames);
        return AgeStatements.wrap(query.append(id).toString());
    }

    @Override
    public String buildCreateLinkQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                       List<String> propertyNames, PersistentProperty relationshipIdentity) {
        return AgeStatements.wrap(super.buildCreateLinkQuery(association, owner, target, propertyNames, relationshipIdentity));
    }

    @Override
    public String buildUpdateLinkQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                       List<String> propertyNames, PersistentProperty relationshipIdentity) {
        return AgeStatements.wrap(super.buildUpdateLinkQuery(association, owner, target, propertyNames, relationshipIdentity));
    }

    @Override
    public String buildUnlinkOthersQuery(Association association, PersistentEntity owner, PersistentEntity target) {
        return AgeStatements.wrap(super.buildUnlinkOthersQuery(association, owner, target));
    }

    @Override
    public String buildUnlinkOtherRelationshipsQuery(Association association, PersistentEntity owner, PersistentEntity target,
                                                     @Nullable PersistentProperty relationshipIdentity) {
        return AgeStatements.wrap(super.buildUnlinkOtherRelationshipsQuery(association, owner, target, relationshipIdentity));
    }

    private static QueryResult wrap(QueryResult result) {
        return new WrappedQueryResult(AgeStatements.wrap(result.getQuery()), result);
    }

    @Override
    protected String identityExpression(PersistentProperty identity, String variable) {
        if (GraphEntities.isNativeId(identity)) {
            if (String.class.getName().equals(identity.getTypeName())) {
                // id() is a number on AGE, which a String parameter never equals
                throw new IllegalArgumentException("Apache AGE assigns numeric identifiers, the database-assigned identifier of ["
                    + identity.getOwner().getName() + "] must be a Long, not a String");
            }
            return "id(" + variable + ")";
        }
        return super.identityExpression(identity, variable);
    }

    /**
     * A vertex has one label, so only the ends of a pattern with the same label can be swapped.
     */
    @Override
    protected @Nullable String onceCondition(String startLabel, String endLabel) {
        return startLabel.equals(endLabel) ? "startNode(" + PATH_RELATIONSHIP + ") = " + PATH_START : null;
    }

    @Override
    protected String labelExpression(PersistentEntity entity) {
        List<String> labels = GraphEntities.labels(entity);
        if (labels.size() > 1) {
            throw new IllegalArgumentException("Apache AGE nodes have a single label, entity [" + entity.getName() + "] declares " + labels);
        }
        for (PersistentProperty property : entity.getPersistentProperties()) {
            if (property.getAnnotationMetadata().hasAnnotation(Labels.class)) {
                throw new IllegalArgumentException("Apache AGE nodes have a single label, entity [" + entity.getName() + "] cannot hold more in @Labels [" + property.getName() + "]");
            }
        }
        return ":" + GraphEntities.escapeName(labels.get(0));
    }

    @Override
    public String buildAddLabelsQuery(PersistentEntity entity, List<String> labels) {
        throw new UnsupportedOperationException("Apache AGE nodes have a single label: dynamic labels are not supported");
    }

    @Override
    protected void appendDynamicRelationships(StringBuilder query, PersistentEntity entity, List<String> columns, List<String> carried) {
        if (GraphEntities.findDynamicRelationships(entity) != null) {
            throw new IllegalArgumentException("Dynamic relationships are not supported by Apache AGE, entity [" + entity.getName() + "] declares them");
        }
    }

    @Override
    public String buildDynamicLinkQuery(PersistentEntity owner, PersistentEntity target, String type) {
        throw new UnsupportedOperationException("Dynamic relationships are not supported by Apache AGE");
    }

    @Override
    protected String existsPattern(String pattern, @Nullable String where) {
        if (where != null) {
            // AGE has no EXISTS subqueries, and a graph id cannot appear in a pattern's property map
            throw new IllegalArgumentException("Apache AGE cannot match a related node by its database identifier: give the target entity an assigned identifier");
        }
        if (pattern.contains("*1..")) {
            // A variable-length pattern inside EXISTS crashes the AGE 1.5 backend
            throw new IllegalArgumentException("Apache AGE cannot test for a chain of relationships in a criterion: use a path finder with @PathLimit");
        }
        // AGE reads a pattern in WHERE only through the EXISTS function
        return "EXISTS(" + pattern + ")";
    }

    @Override
    protected boolean supportsUnboundedPaths() {
        return false;
    }

    /**
     * All shortest paths are the paths up to the maximum depth whose length is the shortest, matched a second time
     * once that length is known. AGE cannot bind the path variable again after the {@code WITH} that dropped it,
     * so the second match binds {@value #ALL_SHORTEST_PATH}, returned as the path.
     */
    @Override
    protected void appendPathMatch(StringBuilder query, PathQueryDefinition definition, String relationship) {
        String pattern = pathPattern(definition, definition.direction(), "(" + PATH_START + ")", relationship, "(" + PATH_END + ")");
        if (definition.kind() == PathQueryDefinition.Kind.ALL_SHORTEST) {
            query.append(MATCH).append(PATH).append(" = ").append(pattern)
                .append(WITH).append(PATH_START).append(", ").append(PATH_END)
                .append(", min(length(").append(PATH).append(")) AS shortest");
            query.append(MATCH).append(ALL_SHORTEST_PATH).append(" = ").append(pattern)
                .append(" WHERE length(").append(ALL_SHORTEST_PATH).append(") = shortest");
        } else {
            query.append(MATCH).append(PATH).append(" = ").append(pattern);
        }
    }

    /**
     * A shortest path is the shortest of the paths up to the maximum depth, kept by a {@code WITH} clause ahead of
     * the {@code RETURN}: a count then counts that one path, and a page can limit the {@code RETURN}.
     *
     * @param query      The query
     * @param definition The definition
     */
    @Override
    protected void appendPathReturn(StringBuilder query, PathQueryDefinition definition) {
        if (definition.kind() == PathQueryDefinition.Kind.ALL_SHORTEST) {
            switch (definition.result()) {
                case COUNT -> query.append(" RETURN count(").append(ALL_SHORTEST_PATH).append(") AS result");
                case EXISTS -> query.append(" RETURN true AS result LIMIT 1");
                default -> query.append(RETURN).append(ALL_SHORTEST_PATH).append(" AS ").append(PATH);
            }
            return;
        }
        if (definition.kind() == PathQueryDefinition.Kind.SHORTEST && definition.result() != PathQueryDefinition.Result.EXISTS) {
            query.append(WITH).append(PATH).append(" ORDER BY length(").append(PATH).append(") LIMIT 1");
        }
        super.appendPathReturn(query, definition);
    }

    /**
     * A query result whose query is the statement that runs it.
     *
     * @param query    The statement
     * @param delegate The result of the Cypher query
     */
    private record WrappedQueryResult(String query, QueryResult delegate) implements QueryResult {

        @Override
        public String getQuery() {
            return query;
        }

        @Override
        public List<String> getQueryParts() {
            return List.of(query);
        }

        @Override
        public @Nullable String getUpdate() {
            return delegate.getUpdate();
        }

        @Override
        public Map<String, String> getParameters() {
            return delegate.getParameters();
        }

        @Override
        public Map<String, DataType> getParameterTypes() {
            return delegate.getParameterTypes();
        }

        @Override
        public List<QueryParameterBinding> getParameterBindings() {
            return delegate.getParameterBindings();
        }

        @Override
        public List<QueryOutParameterBinding> getOutParameterBindings() {
            return delegate.getOutParameterBindings();
        }

        @Override
        public Map<String, String> getAdditionalRequiredParameters() {
            return delegate.getAdditionalRequiredParameters();
        }

        @Override
        public int getMax() {
            return delegate.getMax();
        }

        @Override
        public long getOffset() {
            return delegate.getOffset();
        }

        @Override
        public Sort getSort() {
            return delegate.getSort();
        }

        @Override
        public Collection<JoinPath> getJoinPaths() {
            return delegate.getJoinPaths();
        }
    }
}
