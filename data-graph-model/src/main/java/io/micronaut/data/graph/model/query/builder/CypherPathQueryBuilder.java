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

import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.query.BindingParameter;
import io.micronaut.data.model.query.builder.QueryResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds Cypher queries for path finders and relationship finders.
 *
 * @author graemerocher
 * @since 5.3.0
 */
final class CypherPathQueryBuilder {

    private final CypherQueryBuilder builder;

    CypherPathQueryBuilder(CypherQueryBuilder builder) {
        this.builder = builder;
    }

    QueryResult buildPathQuery(PathQueryDefinition definition) {
        PersistentEntity entity = definition.entity();
        PersistentEntity endEntity = definition.endNodeEntity();
        if (definition.start() != null && definition.endpointProperty() == null && !entity.hasIdentity()) {
            throw new IllegalArgumentException("Entity [" + entity.getName() + "] has no identity to match path endpoints by");
        }
        if (definition.end() != null && definition.endEndpointMatchProperty() == null) {
            throw new IllegalArgumentException("Entity [" + endEntity.getName() + "] has no identity to match path endpoints by");
        }
        CypherQueryBuilder.QueryState state = builder.newQueryState(entity, List.of());
        String label = builder.labelExpression(entity);
        String endLabel = builder.labelExpression(endEntity);
        List<String> conditions = new ArrayList<>();
        if (definition.start() != null) {
            conditions.add(endpointCondition(state, definition.endpointMatchProperty(), definition.endpointProperty() == null, CypherQueryBuilder.PATH_START, definition.start()));
        }
        if (definition.end() != null) {
            conditions.add(endpointCondition(state, definition.endEndpointMatchProperty(), definition.endMatchedByIdentity(), CypherQueryBuilder.PATH_END, definition.end()));
        }
        String types = CypherFragments.relationshipTypes(definition.relationships());
        StringBuilder query = new StringBuilder("MATCH ");
        if (definition.kind() == PathQueryDefinition.Kind.RELATIONSHIPS) {
            appendRelationshipQuery(query, definition, label, endLabel, types, conditions);
        } else {
            appendPathQuery(query, definition, label, endLabel, types, conditions);
        }
        return QueryResult.of(query.toString(), List.of(query.toString()), state.parameterBindings(), state.additionalRequiredParameters());
    }

    private void appendRelationshipQuery(StringBuilder query,
                                         PathQueryDefinition definition,
                                         String label,
                                         String endLabel,
                                         String types,
                                         List<String> conditions) {
        Direction direction = definition.direction();
        if (direction == Direction.UNDIRECTED && (definition.start() == null || definition.end() == null) && !definition.hasDifferentEndEntity()) {
            // Without both endpoints an undirected pattern between nodes of one entity returns each relationship twice;
            // the runtime does the same for a bound direction
            direction = Direction.OUTGOING;
        }
        String onceCondition = definition.matchesEitherDirection() ? builder.onceCondition(label, endLabel) : null;
        if (onceCondition != null) {
            conditions.add(definition.whenUndirected(onceCondition));
        }
        query.append(CypherQueryBuilder.pathPattern(
            definition,
            direction,
            "(" + CypherQueryBuilder.PATH_START + label + ")",
            "[" + CypherQueryBuilder.PATH_RELATIONSHIP + types + "]",
            "(" + CypherQueryBuilder.PATH_END + endLabel + ")"
        ));
        CypherFragments.appendWhere(query, conditions);
        switch (definition.result()) {
            case COUNT -> query.append(" RETURN count(").append(CypherQueryBuilder.PATH_RELATIONSHIP).append(CypherQueryBuilder.CLOSE_AS_RESULT);
            case EXISTS -> query.append(" RETURN true AS result LIMIT 1");
            default -> {
                query.append(CypherQueryBuilder.RETURN).append(CypherQueryBuilder.PATH_RELATIONSHIP).append(", ");
                if (definition.relationshipEntity()) {
                    // The relationship entity reads its target node from the far end of the pattern
                    query.append(CypherQueryBuilder.PATH_START).append(" AS ").append(CypherQueryBuilder.RELATIONSHIP_FROM)
                        .append(", ").append(CypherQueryBuilder.PATH_END).append(" AS ").append(CypherQueryBuilder.RELATIONSHIP_TO);
                } else {
                    query.append("startNode(").append(CypherQueryBuilder.PATH_RELATIONSHIP).append(CypherQueryBuilder.CLOSE_AS).append(CypherQueryBuilder.RELATIONSHIP_FROM)
                        .append(", endNode(").append(CypherQueryBuilder.PATH_RELATIONSHIP).append(CypherQueryBuilder.CLOSE_AS).append(CypherQueryBuilder.RELATIONSHIP_TO);
                }
            }
        }
    }

    private void appendPathQuery(StringBuilder query,
                                 PathQueryDefinition definition,
                                 String label,
                                 String endLabel,
                                 String types,
                                 List<String> conditions) {
        if (definition.kind() != PathQueryDefinition.Kind.ALL) {
            // shortestPath fails on the same node at both ends, which an unconstrained endpoint, or nodes of different
            // entities that share a label, can match
            conditions.add(CypherQueryBuilder.PATH_START + " <> " + CypherQueryBuilder.PATH_END);
        }
        query.append('(').append(CypherQueryBuilder.PATH_START).append(label).append("), (")
            .append(CypherQueryBuilder.PATH_END).append(endLabel).append(')');
        CypherFragments.appendWhere(query, conditions);
        builder.appendPathMatch(query, definition, "[" + types + pathDepth(definition) + "]");
        builder.appendPathReturn(query, definition);
    }

    private String pathDepth(PathQueryDefinition definition) {
        if (definition.maxDepthBound()) {
            return "*1.." + PathQueryDefinition.PATH_LIMIT_TOKEN;
        }
        if (definition.maxDepth() > 0) {
            return "*1.." + definition.maxDepth();
        }
        if (builder.supportsUnboundedPaths()) {
            // A path without a limit is bounded by micronaut.data.graph.max-path-depth at runtime,
            // as a variable-length path visits every path up to its depth
            return "*1.." + PathQueryDefinition.MAX_PATH_DEPTH_TOKEN;
        }
        throw new IllegalArgumentException("This database needs a maximum depth for path queries: add an int parameter annotated with @PathLimit, or annotate the method with @PathLimit(n)");
    }

    private String endpointCondition(CypherQueryBuilder.QueryState state,
                                     PersistentProperty property,
                                     boolean identity,
                                     String variable,
                                     BindingParameter parameter) {
        io.micronaut.data.model.PersistentPropertyPath path = io.micronaut.data.model.PersistentPropertyPath.of(List.of(), property);
        int index = state.pushParameter(parameter, BindingParameter.BindingContext.create()
            .incomingMethodParameterProperty(path)
            .outgoingQueryParameterProperty(path));
        String expression = identity
            ? builder.identityExpression(property, variable)
            : variable + "." + GraphEntities.escapeName(GraphEntities.propertyName(property));
        return expression + " = " + builder.parameterPlaceholder(index);
    }
}
