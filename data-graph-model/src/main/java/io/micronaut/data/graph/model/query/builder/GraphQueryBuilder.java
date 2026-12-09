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

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.graph.model.query.PathQueryDefinition;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.query.builder.QueryBuilder;
import io.micronaut.data.model.query.builder.QueryResult;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * A query builder for a graph query language. Besides the queries of repository methods, it builds path queries at
 * compile time and the queries the runtime uses to read and write nodes.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
public interface GraphQueryBuilder extends QueryBuilder {

    /**
     * Whether explicit queries are sent with their {@code $name} parameters and bound by name, as in Cypher.
     * Otherwise a {@code $name} parameter is rewritten to {@code ?} and bound by position.
     *
     * @return True to bind parameters by name
     */
    default boolean usesDollarParameters() {
        return true;
    }

    /**
     * Builds a query for paths or relationships between nodes.
     *
     * @param definition The definition
     * @return The query
     */
    QueryResult buildPathQuery(PathQueryDefinition definition);

    /**
     * Builds the query that finds a node by its identifier, bound to the parameter {@code id}.
     *
     * @param entity The entity
     * @return The query
     */
    String buildFindByIdQuery(PersistentEntity entity);

    /**
     * Builds the query that finds which of the assigned identifiers bound to {@code ids} already exist as nodes of
     * the entity, returning each existing identifier in the first column. Returns null when batched existence checks
     * are not supported or the entity has no assigned identifier.
     *
     * @param entity The entity
     * @return The query, or null
     * @since 5.3.0
     */
    default @Nullable String buildFindExistingIdsQuery(PersistentEntity entity) {
        return null;
    }

    /**
     * Builds the query that finds all nodes of an entity.
     *
     * @param entity The entity
     * @return The query
     */
    String buildFindAllQuery(PersistentEntity entity);

    /**
     * Builds the query that counts all nodes of an entity.
     *
     * @param entity The entity
     * @return The query
     */
    String buildCountAllQuery(PersistentEntity entity);

    /**
     * Builds the query that writes a node.
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties to write
     * @param idPresent     Whether the identifier is set
     * @return The query
     */
    String buildWriteNodeQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent);

    /**
     * Builds the query that inserts a node with an assigned identifier, which writes nothing and returns no rows when
     * a node with the identifier exists. The parameters are bound as in
     * {@link #buildWriteNodeQuery(PersistentEntity, List, boolean)}.
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties to write
     * @return The query
     * @since 5.3.0
     */
    default String buildInsertNodeQuery(PersistentEntity entity, List<String> propertyNames) {
        throw new UnsupportedOperationException("Node inserts are not supported by " + getClass().getSimpleName());
    }

    /**
     * Builds the query that deletes all nodes of an entity with their relationships, returning their count.
     *
     * @param entity The entity
     * @return The query
     */
    String buildDeleteAllQuery(PersistentEntity entity);

    /**
     * Completes a query written in the database's query language into the statement the driver runs. Applied when
     * repositories are compiled to explicit queries, and at runtime to queries passed to the repository operations.
     *
     * @param query The query
     * @return The statement
     * @throws IllegalArgumentException if the database cannot run the query
     */
    default String finishQuery(String query) {
        return query;
    }

    /**
     * Builds the query that deletes a node by its identifier, with its relationships.
     *
     * @param entity The entity
     * @return The query
     */
    String buildDeleteByIdQuery(PersistentEntity entity);

    /**
     * Builds the query that deletes nodes of an entity by their identifiers, bound to {@code ids}, with their
     * relationships, returning the number of deleted nodes. Returns null when batched node deletes are not supported.
     *
     * @param entity The entity
     * @return The query, or null
     * @since 5.3.0
     */
    default @Nullable String buildDeleteByIdsQuery(PersistentEntity entity) {
        return null;
    }

    /**
     * Builds the query that updates a node with a {@code @Version} property only when the stored version still matches.
     * The identifier is bound to {@code $id}, the version read with the entity to {@code $version} and the property
     * values to {@code $v0}, {@code $v1} and so on. The query returns no rows when the version no longer matches.
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties to write
     * @return The query
     * @since 5.3.0
     */
    default String buildUpdateVersionedNodeQuery(PersistentEntity entity, List<String> propertyNames) {
        throw new UnsupportedOperationException("Versioned node updates are not supported by " + getClass().getSimpleName());
    }

    /**
     * Builds the query that deletes a node with a {@code @Version} property only when the stored version still matches,
     * returning the number of deleted nodes. The identifier is bound to {@code $id} and the version to {@code $version}.
     *
     * @param entity The entity
     * @return The query
     * @since 5.3.0
     */
    default String buildDeleteVersionedNodeQuery(PersistentEntity entity) {
        throw new UnsupportedOperationException("Versioned node deletes are not supported by " + getClass().getSimpleName());
    }

    /**
     * Builds the statements that create the indexes and unique constraints of a node entity when they do not exist
     * yet, see {@link io.micronaut.data.graph.model.GraphIndex#of(PersistentEntity)}.
     *
     * @param entity The entity
     * @return The statements, empty if the database gets no indexes from graph repositories
     * @since 5.3.0
     */
    default List<String> buildCreateIndexStatements(PersistentEntity entity) {
        return List.of();
    }

    /**
     * Whether nodes can be written in batches with {@link #buildWriteNodesQuery(PersistentEntity, List, boolean, boolean)}.
     *
     * @return True if batched node writes are supported
     * @since 5.3.0
     */
    default boolean supportsBatchNodeWrites() {
        return false;
    }

    /**
     * Whether batched node writes can merge nodes on assigned identifiers. When they cannot, nodes with assigned
     * identifiers are written one at a time.
     *
     * @return True if a batch can merge nodes
     * @since 5.3.0
     */
    default boolean supportsBatchedMerge() {
        return supportsBatchNodeWrites();
    }

    /**
     * Builds the query that writes a batch of nodes, bound to {@code $rows}: a list of maps holding the position of the
     * node in the batch under {@code position}, its identifier under {@code id}, the version it was read with under
     * {@code version} and its properties under {@code properties}. The query returns a row with the index and
     * identifier of each node it wrote.
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties every node of the batch writes
     * @param idPresent     Whether the nodes have identifiers: nodes with database-assigned identifiers are created without
     * @param versioned     Whether the nodes are only updated while they still have the version they were read with
     * @return The query
     * @since 5.3.0
     */
    default String buildWriteNodesQuery(PersistentEntity entity, List<String> propertyNames, boolean idPresent, boolean versioned) {
        throw new UnsupportedOperationException("Batched node writes are not supported by " + getClass().getSimpleName());
    }

    /**
     * Builds the query that inserts a batch of nodes with assigned identifiers, bound like
     * {@link #buildWriteNodesQuery(PersistentEntity, List, boolean, boolean)}, which writes nothing and returns no rows
     * when a node has one of the identifiers. It is used when {@link #supportsBatchedMerge()} is true.
     *
     * @param entity        The entity
     * @param propertyNames The stored names of the properties every node of the batch writes
     * @return The query
     * @since 5.3.0
     */
    default String buildInsertNodesQuery(PersistentEntity entity, List<String> propertyNames) {
        throw new UnsupportedOperationException("Batched node inserts are not supported by " + getClass().getSimpleName());
    }

    /**
     * Builds the query that links two nodes with the relationship of an association.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties to write
     * @param relationshipIdentity The identity of the relationship entity, or null if none
     * @return The query
     */
    String buildLinkQuery(Association association,
                          PersistentEntity owner,
                          PersistentEntity target,
                          List<String> propertyNames,
                          @Nullable PersistentProperty relationshipIdentity);

    /**
     * Whether relationships can be merged in batches with
     * {@link #buildLinksQuery(Association, PersistentEntity, PersistentEntity, List, PersistentProperty)}.
     *
     * @return True if batched link writes are supported
     * @since 5.3.0
     */
    default boolean supportsBatchedLinks() {
        return false;
    }

    /**
     * Builds the query that links an owner to many target nodes with the relationship of an association, bound to
     * {@code $rows}: a list of maps holding the position of the link in the batch under {@code position}, the
     * identifier of the owner under {@code from}, the identifier of the target under {@code to} and the properties
     * of the relationship under {@code properties}. The query returns a row with the position and the identifier of
     * each relationship it merged.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties every row writes
     * @param relationshipIdentity The identity of the relationship entity, or null if none
     * @return The query
     * @since 5.3.0
     */
    default String buildLinksQuery(Association association,
                                   PersistentEntity owner,
                                   PersistentEntity target,
                                   List<String> propertyNames,
                                   @Nullable PersistentProperty relationshipIdentity) {
        throw new UnsupportedOperationException("Batched link writes are not supported by " + getClass().getSimpleName());
    }

    /**
     * Builds the query that links two nodes with an outgoing relationship of a type the owner does not declare.
     * The identifiers of the owner and the target are bound to {@code $from} and {@code $to}.
     *
     * @param owner  The entity of the owning node
     * @param target The entity of the target node
     * @param type   The relationship type
     * @return The query
     */
    default String buildDynamicLinkQuery(PersistentEntity owner, PersistentEntity target, String type) {
        throw new UnsupportedOperationException("Dynamic relationships are not supported by this database");
    }

    /**
     * Builds the query that adds labels to a node, identified by the parameter {@code id}.
     *
     * @param entity The entity
     * @param labels The labels to add
     * @return The query
     */
    default String buildAddLabelsQuery(PersistentEntity entity, List<String> labels) {
        throw new UnsupportedOperationException("Dynamic labels are not supported by this database");
    }

    /**
     * Builds the query that creates a new relationship entity between two nodes, which may already be connected by
     * another one.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties to write
     * @param relationshipIdentity The identity of the relationship entity
     * @return The query
     */
    String buildCreateLinkQuery(Association association,
                                PersistentEntity owner,
                                PersistentEntity target,
                                List<String> propertyNames,
                                PersistentProperty relationshipIdentity);

    /**
     * Builds the query that updates a saved relationship entity, matched by its identifier in the parameter
     * {@code id}. It returns no row if the relationship no longer connects the two nodes.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param propertyNames        The stored names of the relationship properties to write
     * @param relationshipIdentity The identity of the relationship entity
     * @return The query
     */
    String buildUpdateLinkQuery(Association association,
                                PersistentEntity owner,
                                PersistentEntity target,
                                List<String> propertyNames,
                                PersistentProperty relationshipIdentity);

    /**
     * Builds the query that removes the relationships of a single-valued association to any node but the given one.
     *
     * @param association The association
     * @param owner       The entity that declares the association
     * @param target      The node entity at the far end
     * @return The query
     */
    String buildUnlinkOthersQuery(Association association, PersistentEntity owner, PersistentEntity target);

    /**
     * Builds the query that removes the relationships of a single-valued relationship entity, all but the one with the
     * given identity to the given node.
     *
     * @param association          The association
     * @param owner                The entity that declares the association
     * @param target               The node entity at the far end
     * @param relationshipIdentity The identity of the relationship to keep, or null to keep none
     * @return The query
     */
    String buildUnlinkOtherRelationshipsQuery(Association association,
                                              PersistentEntity owner,
                                              PersistentEntity target,
                                              @Nullable PersistentProperty relationshipIdentity);

    /**
     * Renders the expression that sorts by the identifier of the root node, which a database-assigned identifier
     * does not hold as a property.
     *
     * @param identity The identity property
     * @return The expression
     */
    String rootIdentityExpression(PersistentProperty identity);
}
