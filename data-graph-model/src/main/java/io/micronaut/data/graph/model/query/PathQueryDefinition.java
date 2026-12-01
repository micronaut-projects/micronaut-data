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
package io.micronaut.data.graph.model.query;

import io.micronaut.data.graph.annotation.Direction;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.query.BindingParameter;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Describes a query for paths or relationships between nodes of an entity.
 *
 * @param entity        The node entity at the start, and at the end unless {@code endEntity} is set
 * @param kind          The kind of query
 * @param result        What the query returns
 * @param relationships The associations whose relationship types may be traversed; empty for any type
 * @param direction     The direction to traverse
 * @param maxDepth      The maximum number of relationships, or -1 for no bound
 * @param maxDepthBound Whether the maximum is a method argument rather than {@code maxDepth}
 * @param start         The value matching the start node, or null for any node
 * @param end           The value matching the end node, or null for any node
 * @param endpointProperty The property the start node is matched by, or null for the identity
 * @param endEntity     The node entity at the end, or null for {@code entity}
 * @param endEndpointProperty The property the end node is matched by, which is the identity of the end entity when
 * it is matched by identity while the start node is matched by a property, or null for {@code endpointProperty}
 * @param directionBound Whether the direction is a method argument rather than {@code direction}
 * @param relationshipEntity Whether a relationship query returns the relationship entity rather than the relationship
 * @author graemerocher
 * @since 5.3.0
 */
public record PathQueryDefinition(PersistentEntity entity,
                                  Kind kind,
                                  Result result,
                                  List<Association> relationships,
                                  Direction direction,
                                  int maxDepth,
                                  boolean maxDepthBound,
                                  @Nullable BindingParameter start,
                                  @Nullable BindingParameter end,
                                  @Nullable PersistentProperty endpointProperty,
                                  @Nullable PersistentEntity endEntity,
                                  @Nullable PersistentProperty endEndpointProperty,
                                  boolean directionBound,
                                  boolean relationshipEntity) {

    /**
     * The token in a query that the runtime replaces with the path limit argument.
     */
    public static final String PATH_LIMIT_TOKEN = "$__pathLimit";

    /**
     * The token in a query that the runtime replaces with the configured maximum path depth, for a path query
     * that declares no limit.
     */
    public static final String MAX_PATH_DEPTH_TOKEN = "$__maxPathDepth";

    /**
     * The token before the relationship pattern that the runtime replaces according to the direction argument:
     * {@code <-} for an incoming direction, {@code -} otherwise.
     */
    public static final String PATH_LEFT_TOKEN = "$__pathLeft";

    /**
     * The token after the relationship pattern that the runtime replaces according to the direction argument:
     * {@code ->} for an outgoing direction, {@code -} otherwise.
     */
    public static final String PATH_RIGHT_TOKEN = "$__pathRight";

    /**
     * The token in a query, followed by a depth, that holds the depth of a criterion. The runtime checks the depth
     * against the configured maximum and replaces the token with it.
     */
    public static final String CRITERIA_DEPTH_TOKEN = "$__pathDepth";

    /**
     * A definition whose endpoints are matched by identifier.
     *
     * @param entity        The node entity at both ends
     * @param kind          The kind of query
     * @param result        What the query returns
     * @param relationships The associations whose relationship types may be traversed; empty for any type
     * @param direction     The direction to traverse
     * @param maxDepth      The maximum number of relationships, or -1 for no bound
     * @param maxDepthBound Whether the maximum is a method argument rather than {@code maxDepth}
     * @param start         The identifier of the start node, or null for any node
     * @param end           The identifier of the end node, or null for any node
     * @deprecated Use the canonical constructor
     */
    @Deprecated(since = "5.3.0")
    public PathQueryDefinition(PersistentEntity entity, Kind kind, Result result, List<Association> relationships,
                               Direction direction, int maxDepth, boolean maxDepthBound,
                               @Nullable BindingParameter start, @Nullable BindingParameter end) {
        this(entity, kind, result, relationships, direction, maxDepth, maxDepthBound, start, end, null, null, null, false, false);
    }

    /**
     * A definition whose endpoints are nodes of the same entity matched by one property.
     *
     * @param entity           The node entity at both ends
     * @param kind             The kind of query
     * @param result           What the query returns
     * @param relationships    The associations whose relationship types may be traversed; empty for any type
     * @param direction        The direction to traverse
     * @param maxDepth         The maximum number of relationships, or -1 for no bound
     * @param maxDepthBound    Whether the maximum is a method argument rather than {@code maxDepth}
     * @param start            The value matching the start node, or null for any node
     * @param end              The value matching the end node, or null for any node
     * @param endpointProperty The property the endpoints are matched by, or null for the identity
     * @deprecated Use the canonical constructor
     */
    @Deprecated(since = "5.3.0")
    public PathQueryDefinition(PersistentEntity entity, Kind kind, Result result, List<Association> relationships,
                               Direction direction, int maxDepth, boolean maxDepthBound,
                               @Nullable BindingParameter start, @Nullable BindingParameter end,
                               @Nullable PersistentProperty endpointProperty) {
        this(entity, kind, result, relationships, direction, maxDepth, maxDepthBound, start, end, endpointProperty, null, null, false, false);
    }

    /**
     * @return The property the start node is matched by: {@link #endpointProperty()}, or the identity of the entity
     */
    public PersistentProperty endpointMatchProperty() {
        return endpointProperty != null ? endpointProperty : entity.getIdentity();
    }

    /**
     * @return The node entity at the end: {@link #endEntity()}, or {@link #entity()}
     */
    public PersistentEntity endNodeEntity() {
        return endEntity != null ? endEntity : entity;
    }

    /**
     * @return The property the end node is matched by: {@link #endEndpointProperty()}, {@link #endpointProperty()},
     * or the identity of the end entity
     */
    public PersistentProperty endEndpointMatchProperty() {
        if (endEndpointProperty != null) {
            return endEndpointProperty;
        }
        if (endpointProperty != null) {
            return endpointProperty;
        }
        return endNodeEntity().getIdentity();
    }

    /**
     * @return Whether the end node is matched by its identity, which a query builder may render as a native id
     * expression, rather than by a stored property
     */
    public boolean endMatchedByIdentity() {
        PersistentProperty property = endEndpointMatchProperty();
        PersistentProperty identity = endNodeEntity().getIdentity();
        return property != null && identity != null && property.getName().equals(identity.getName());
    }

    /**
     * @return Whether the end node is of another entity than the start node
     */
    public boolean hasDifferentEndEntity() {
        return endEntity != null && !endEntity.getName().equals(entity.getName());
    }

    /**
     * Whether a relationship query can match a relationship in both directions: one between any nodes of two entities,
     * which a node can be of at the same time.
     *
     * @return Whether a relationship may be matched twice
     */
    public boolean matchesEitherDirection() {
        return kind == Kind.RELATIONSHIPS && result != Result.EXISTS && hasDifferentEndEntity()
            && (start == null || end == null) && (directionBound || direction == Direction.UNDIRECTED);
    }

    /**
     * Limits a condition to an undirected pattern.
     *
     * @param condition The condition
     * @return The condition, or one that holds when the direction argument is not undirected
     */
    public String whenUndirected(String condition) {
        // The runtime replaces the tokens of the pattern, and these with it
        return directionBound ? "('" + PATH_LEFT_TOKEN + PATH_RIGHT_TOKEN + "' <> '--' OR " + condition + ')' : condition;
    }

    /**
     * @param result The result
     * @return This definition returning the given result
     */
    public PathQueryDefinition withResult(Result result) {
        return new PathQueryDefinition(entity, kind, result, relationships, direction, maxDepth, maxDepthBound, start, end,
            endpointProperty, endEntity, endEndpointProperty, directionBound, relationshipEntity);
    }

    /**
     * The kind of path query.
     */
    public enum Kind {
        /**
         * One shortest path.
         */
        SHORTEST,
        /**
         * All shortest paths.
         */
        ALL_SHORTEST,
        /**
         * All paths up to the maximum depth.
         */
        ALL,
        /**
         * The relationships between nodes rather than paths.
         */
        RELATIONSHIPS
    }

    /**
     * What a path query returns.
     */
    public enum Result {
        /**
         * The paths or relationships.
         */
        ELEMENTS,
        /**
         * The number of paths or relationships.
         */
        COUNT,
        /**
         * Whether any path or relationship exists.
         */
        EXISTS
    }
}
