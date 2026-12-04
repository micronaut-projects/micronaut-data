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

import io.micronaut.core.beans.BeanProperty;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.annotation.TargetNode;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.graph.runtime.GraphEntityMapper;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The target side of a relationship association: the entity of the target node and, when the association holds
 * relationship entities, the association of the relationship entity that holds the target node and the identity of
 * the relationship.
 *
 * @param associated        The associated entity: the relationship entity, or the target node entity
 * @param targetAssociation The association of the relationship entity that holds the target node, or null
 * @param entity            The entity of the target node
 * @param identity          The identity of the relationship entity, or null
 */
record RelationshipTarget(RuntimePersistentEntity<Object> associated,
                          @Nullable RuntimeAssociation<Object> targetAssociation,
                          RuntimePersistentEntity<Object> entity,
                          @Nullable RuntimePersistentProperty<Object> identity) {

    @SuppressWarnings("unchecked")
    static RelationshipTarget of(RuntimeAssociation<?> association) {
        RuntimePersistentEntity<Object> associated = (RuntimePersistentEntity<Object>) association.getAssociatedEntity();
        if (!GraphEntities.isRelationshipEntity(associated)) {
            return new RelationshipTarget(associated, null, associated, null);
        }
        RuntimeAssociation<Object> targetAssociation = targetNode(associated);
        RuntimePersistentEntity<Object> entity = (RuntimePersistentEntity<Object>) targetAssociation.getAssociatedEntity();
        return new RelationshipTarget(associated, targetAssociation, entity, associated.hasIdentity() ? associated.getIdentity() : null);
    }

    /**
     * The instances a relationship property holds: the elements of an iterable value that are not null, or the
     * value itself.
     *
     * @param value The value of the property
     * @return The related instances
     */
    static List<Object> relatedItems(@Nullable Object value) {
        List<Object> items = new ArrayList<>();
        if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (item != null) {
                    items.add(item);
                }
            }
        } else if (value != null) {
            items.add(value);
        }
        return items;
    }

    /**
     * Whether two lists hold the same instances in the same order.
     *
     * @param items   The instances before a write
     * @param written The instances after the write
     * @return True if the write changed none of them
     */
    static boolean sameItems(List<Object> items, List<Object> written) {
        if (items.size() != written.size()) {
            return false;
        }
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) != written.get(i)) {
                return false;
            }
        }
        return true;
    }

    boolean isRelationshipEntity() {
        return targetAssociation != null;
    }

    /**
     * The nodes the items relate the owner to: the items themselves, or the target nodes of relationship entities.
     *
     * @param items The related instances
     * @return The target nodes, in the order of the items
     */
    List<Object> targets(List<Object> items) {
        if (targetAssociation == null) {
            return items;
        }
        List<Object> targets = new ArrayList<>(items.size());
        for (Object item : items) {
            Object target = targetAssociation.getProperty().get(item);
            if (target == null) {
                throw new DataAccessException("Relationship [" + associated.getSimpleName() + "] has no @TargetNode value");
            }
            targets.add(target);
        }
        return targets;
    }

    /**
     * The items after their target nodes were saved: a node is its saved instance, a relationship entity keeps its
     * instance with the saved target node set. An instance held twice is one written instance.
     *
     * @param items        The related instances
     * @param savedTargets The saved target nodes, in the order of the items
     * @return The written items, in the order of the items
     */
    List<Object> written(List<Object> items, List<Object> savedTargets) {
        if (targetAssociation == null) {
            return new ArrayList<>(savedTargets);
        }
        BeanProperty<Object, Object> property = targetAssociation.getProperty();
        List<Object> written = new ArrayList<>(items.size());
        Map<Object, Object> byItem = new IdentityHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            Object savedTarget = savedTargets.get(i);
            written.add(byItem.computeIfAbsent(items.get(i), item -> savedTarget == property.get(item) ? item : AbstractGraphRepositoryOperations.withProperty(property, item, savedTarget)));
        }
        return written;
    }

    /**
     * Plans the rows that link the owner to its saved targets, one per written item.
     *
     * @param association  The association
     * @param mapper       The mapper that encodes the identifiers and the relationship properties
     * @param fromId       The encoded identifier of the owner
     * @param written      The written items
     * @param savedTargets The saved target nodes, in the order of the items
     * @return The rows
     */
    List<LinkRow> linkRows(RuntimeAssociation<?> association,
                                                             GraphEntityMapper mapper,
                                                             @Nullable Object fromId,
                                                             List<Object> written,
                                                             List<Object> savedTargets) {
        List<LinkRow> rows = new ArrayList<>(written.size());
        for (int i = 0; i < written.size(); i++) {
            Map<String, Object> properties = isRelationshipEntity() ? mapper.writeProperties(associated, written.get(i)) : Map.of();
            rows.add(linkRow(association, i, fromId, mapper.writeIdentity(entity, savedTargets.get(i)), properties));
        }
        return rows;
    }

    /**
     * Sets the identifier the database generated for a relationship on its written relationship entity.
     *
     * @param mapper         The mapper that decodes the identifier
     * @param item           The written relationship entity
     * @param relationshipId The identifier of the relationship, or null
     * @return The relationship entity with its identifier
     */
    Object withRelationshipId(GraphEntityMapper mapper, Object item, @Nullable Object relationshipId) {
        if (identity == null || relationshipId == null || !GraphEntities.isNativeId(identity)) {
            return item;
        }
        return AbstractGraphRepositoryOperations.withProperty(identity.getProperty(), item, mapper.readValue(identity, relationshipId));
    }

    /**
     * Plans the row of a relationship in a batched link write.
     *
     * @param association The association
     * @param position    The position of the relationship in the batch
     * @param fromId      The identifier of the owner
     * @param toId        The identifier of the target
     * @param properties  The relationship properties
     * @return The row
     */
    static LinkRow linkRow(RuntimeAssociation<?> association, int position, @Nullable Object fromId, @Nullable Object toId, Map<String, Object> properties) {
        if (fromId == null || toId == null) {
            throw new DataAccessException("Cannot link [" + association.getName() + "] without the identifiers of both nodes");
        }
        return new LinkRow(position, fromId, toId, properties);
    }

    /**
     * Checks that a batched link write merged the relationship of every row.
     *
     * @param association The association
     * @param records     The rows the write returned
     * @param expected    The number of relationships in the batch
     */
    static void checkLinked(RuntimeAssociation<?> association, List<GraphRecord> records, int expected) {
        Set<Integer> positions = new HashSet<>();
        for (GraphRecord record : records) {
            if (record.get(CypherQueryBuilder.ROW_POSITION) instanceof Number number) {
                positions.add(number.intValue());
            }
        }
        if (positions.size() != expected) {
            throw new DataAccessException("Could not link [" + association.getName() + "]: expected to write " + expected
                + " relationships but wrote " + positions.size() + ", one of the nodes does not exist");
        }
    }

    /**
     * Groups the rows of the links of an association by the properties they write, as every row of a batched
     * write sets the same properties. The rows of one pair of nodes are one relationship, which a database that
     * checks for it per row would otherwise create for each, and the last row wins as it does when they are written
     * one at a time.
     *
     * @param rows The rows
     * @return The rows by property names
     */
    static Map<List<String>, List<LinkRow>> groupLinkRows(List<LinkRow> rows) {
        Map<List<String>, Map<List<Object>, LinkRow>> groups = new LinkedHashMap<>();
        for (LinkRow row : rows) {
            groups.computeIfAbsent(List.copyOf(row.properties().keySet()), k -> new LinkedHashMap<>()).put(List.of(row.fromId(), row.toId()), row);
        }
        Map<List<String>, List<LinkRow>> distinct = new LinkedHashMap<>();
        groups.forEach((names, group) -> distinct.put(names, new ArrayList<>(group.values())));
        return distinct;
    }

    /**
     * Whether saving the owner of an association creates a related node that has no identifier yet.
     *
     * @param association The association
     * @return True if new related nodes are created
     */
    static boolean cascadesPersist(RuntimeAssociation<?> association) {
        Relation.Cascade cascade = GraphEntities.cascade(association);
        return cascade == Relation.Cascade.ALL || cascade == Relation.Cascade.PERSIST;
    }

    /**
     * Whether saving the owner of an association updates a related node that has an identifier.
     *
     * @param association The association
     * @return True if existing related nodes are updated
     */
    static boolean cascadesUpdate(RuntimeAssociation<?> association) {
        Relation.Cascade cascade = GraphEntities.cascade(association);
        return cascade == Relation.Cascade.ALL || cascade == Relation.Cascade.UPDATE;
    }

    /**
     * The error for a related node that cannot be linked because it has no identifier and the association
     * does not create related nodes.
     *
     * @param association The association
     * @param owner       The owning entity
     * @param target      The target entity
     * @return The exception
     */
    static DataAccessException targetNotPersisted(RuntimeAssociation<?> association, RuntimePersistentEntity<?> owner, RuntimePersistentEntity<?> target) {
        return new DataAccessException("Cannot link [" + association.getName() + "] of [" + owner.getSimpleName() + "] to a [" + target.getSimpleName()
            + "] without an identifier: the relationship cascades " + GraphEntities.cascade(association) + ", so the related node must be saved first");
    }

    /**
     * Reads the identifier of the relationship a link query wrote.
     *
     * @param association The association
     * @param mode        How the relationship was written
     * @param records     The rows the link returned
     * @return The identifier, or null, which for an update means no such relationship connects the nodes
     */
    static @Nullable Object linkedRelationshipId(RuntimeAssociation<?> association, LinkMode mode, List<GraphRecord> records) {
        if (records.isEmpty()) {
            if (mode == LinkMode.UPDATE) {
                return null;
            }
            throw new DataAccessException("Could not link [" + association.getName() + "]: one of the nodes does not exist");
        }
        return records.get(0).get(CypherQueryBuilder.ID_PARAMETER);
    }

    /**
     * Resolves the targets of a group of nodes to save that a save before the group wrote through the relationships
     * of another node: the saved instance stands for them. An immutable versioned node would otherwise be written
     * again with the version it had before.
     *
     * @param group   The positions of the targets to save, by target; those that were written are removed
     * @param saved   The saved instances by the instances the saves were called with
     * @param results The saved instances by position
     * @param <E>     The target type
     */
    static <E> void resolveSaved(Map<E, List<Integer>> group, Map<Object, Object> saved, List<E> results) {
        List<E> written = new ArrayList<>();
        group.forEach((target, positions) -> {
            Object existing = saved.get(target);
            if (existing != null) {
                written.add(target);
                for (int position : positions) {
                    results.set(position, (E) existing);
                }
            }
        });
        written.forEach(group::remove);
    }

    /**
     * The targets of a relationship to save, sorted by what saving them does: the positions of the targets to insert
     * and of those to update, by target, and the saved instances by position.
     *
     * @param <E> The target type
     */
    static final class TargetGroups<E> {
        final List<E> results;
        final Map<E, List<Integer>> toInsert = new IdentityHashMap<>();
        final Map<E, List<Integer>> toUpdate = new IdentityHashMap<>();
        private final RuntimeAssociation<?> association;
        private final RuntimePersistentEntity<?> owner;
        private final RuntimePersistentEntity<E> entity;
        private final boolean cascadesPersist;
        private final boolean cascadesUpdate;

        /**
         * @param association The association
         * @param owner       The owning entity
         * @param entity      The target entity
         * @param size        The number of targets
         */
        TargetGroups(RuntimeAssociation<?> association, RuntimePersistentEntity<?> owner, RuntimePersistentEntity<E> entity, int size) {
            this.association = association;
            this.owner = owner;
            this.entity = entity;
            this.cascadesPersist = cascadesPersist(association);
            this.cascadesUpdate = cascadesUpdate(association);
            this.results = new ArrayList<>(Collections.nCopies(size, (E) null));
        }

        /**
         * @param position The position of the target
         * @param target   The target
         * @param saved    The saved instances by the instances the saves were called with
         * @return Whether the target was saved before, which makes its saved instance the result
         */
        boolean resolved(int position, E target, Map<Object, Object> saved) {
            Object existing = saved.get(target);
            if (existing == null) {
                return false;
            }
            results.set(position, (E) existing);
            return true;
        }

        /**
         * Sorts a target that was not saved before.
         *
         * @param position The position of the target
         * @param target   The target
         * @param isNew    Whether the target is written for the first time
         * @throws DataAccessException if the target is new and the association does not cascade persists
         */
        void add(int position, E target, boolean isNew) {
            if (isNew) {
                if (!cascadesPersist) {
                    throw targetNotPersisted(association, owner, entity);
                }
                toInsert.computeIfAbsent(target, k -> new ArrayList<>()).add(position);
            } else if (cascadesUpdate) {
                toUpdate.computeIfAbsent(target, k -> new ArrayList<>()).add(position);
            } else {
                results.set(position, target);
            }
        }
    }

    static RuntimeAssociation<Object> targetNode(RuntimePersistentEntity<?> relationshipEntity) {
        for (RuntimePersistentProperty<?> property : relationshipEntity.getPersistentProperties()) {
            if (property instanceof RuntimeAssociation<?> association && property.getAnnotationMetadata().hasStereotype(TargetNode.class)) {
                return (RuntimeAssociation<Object>) association;
            }
        }
        throw new DataAccessException("Relationship entity [" + relationshipEntity.getName() + "] has no @TargetNode property");
    }

    /**
     * The row of a relationship in a batched link write.
     *
     * @param position   The position of the relationship in the batch
     * @param fromId     The encoded identifier of the owner
     * @param toId       The encoded identifier of the target
     * @param properties The encoded relationship properties by stored name
     */
    record LinkRow(int position, Object fromId, Object toId, Map<String, Object> properties) {
    }

    /**
     * How a relationship is written. Relationship entities with an identifier can be told apart, so two of them may
     * connect the same nodes. Any other relationship is identified by its nodes and type.
     */
    enum LinkMode {
        MERGE, CREATE, UPDATE
    }
}
