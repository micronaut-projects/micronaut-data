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
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.runtime.GraphEntityMapper;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the relationships of a saved entity, saving new target nodes first and unlinking replaced single-valued
 * relationships.
 *
 * @param <T> The owning entity type
 * @author graemerocher
 * @since 5.3.0
 */
final class GraphRelationshipWriter<T> {

    private final AbstractGraphRepositoryOperations operations;
    private final AbstractGraphRepositoryOperations.Persister persister;
    private final RuntimePersistentEntity<T> persistentEntity;
    private final T original;
    private final @Nullable String addLabels;
    private final boolean created;
    private T entity;

    GraphRelationshipWriter(AbstractGraphRepositoryOperations operations,
                            AbstractGraphRepositoryOperations.Persister persister,
                            RuntimePersistentEntity<T> persistentEntity,
                            T original,
                            T entity,
                            @Nullable String addLabels,
                            boolean created) {
        this.operations = operations;
        this.persister = persister;
        this.persistentEntity = persistentEntity;
        this.original = original;
        this.entity = entity;
        this.addLabels = addLabels;
        this.created = created;
    }

    T write() {
        AbstractGraphRepositoryOperations.GraphQuery labels = operations.planAddLabels(persistentEntity, addLabels, entity);
        if (labels != null) {
            persister.run(labels);
        }
        persister.written(original, entity);
        writeRelationships();
        writeDynamicRelationships();
        return entity;
    }

    private void writeRelationships() {
        for (RuntimePersistentProperty<T> property : persistentEntity.getPersistentProperties()) {
            if (property instanceof RuntimeAssociation<T> association && GraphEntities.isRelationship(association)) {
                writeRelationship(association);
            }
        }
    }

    private void writeRelationship(RuntimeAssociation<T> association) {
        GraphEntityMapper mapper = operations.mapper;
        BeanProperty<T, Object> beanProperty = association.getProperty();
        Object value = beanProperty.get(entity);
        List<Object> items = RelationshipTarget.relatedItems(value);
        if (items.isEmpty()) {
            return;
        }
        RelationshipTarget target = RelationshipTarget.of(association);
        List<Object> targets = target.targets(items);
        List<Object> savedTargets = persister.saveTargets(association, persistentEntity, target.entity(), targets);
        Object fromId = mapper.writeIdentity(persistentEntity, entity);
        List<Object> written = operations.populateRelationshipIds(target, target.written(items, savedTargets));
        List<RelationshipTarget.LinkRow> rows = target.linkRows(association, mapper, fromId, written, savedTargets);
        RuntimePersistentProperty<Object> identity = target.identity();
        // A single-valued association has one row
        if (identity == null) {
            unlinkOthers(association, target.entity(), fromId, rows.get(0).toId());
            runLinks(association, target.entity(), rows);
        } else {
            unlinkOtherRelationships(association, target.entity(), identity, fromId, rows.get(0).toId(), mapper.writeIdentity(target.associated(), written.get(0)));
            runIdentifiedLinks(association, target, rows, written);
        }
        entity = operations.withWritten(beanProperty, entity, value instanceof Iterable<?>, items, written);
    }

    private void runLinks(RuntimeAssociation<T> association, RuntimePersistentEntity<?> target, List<RelationshipTarget.LinkRow> rows) {
        for (Map.Entry<List<String>, List<RelationshipTarget.LinkRow>> group : RelationshipTarget.groupLinkRows(rows).entrySet()) {
            List<RelationshipTarget.LinkRow> batch = group.getValue();
            if (batch.size() > 1 && operations.queryBuilder.supportsBatchedLinks()) {
                AbstractGraphRepositoryOperations.GraphQuery query = operations.planLinks(association, persistentEntity, target, batch, group.getKey());
                RelationshipTarget.checkLinked(association, persister.run(query).records(), batch.size());
            } else {
                for (RelationshipTarget.LinkRow row : batch) {
                    runLink(association, target, row.fromId(), row.toId(), row.properties(), null, RelationshipTarget.LinkMode.MERGE, null);
                }
            }
        }
    }

    private void runIdentifiedLinks(RuntimeAssociation<T> association, RelationshipTarget target, List<RelationshipTarget.LinkRow> rows, List<Object> written) {
        GraphEntityMapper mapper = operations.mapper;
        Map<Object, Object> linked = new IdentityHashMap<>();
        for (RelationshipTarget.LinkRow row : rows) {
            Object item = written.get(row.position());
            Object done = linked.get(item);
            if (done == null) {
                Object savedId = mapper.writeIdentity(target.associated(), item);
                Object id = savedId == null ? null : runLink(association, target.entity(), row.fromId(), row.toId(), row.properties(), target.identity(), RelationshipTarget.LinkMode.UPDATE, savedId);
                if (id == null) {
                    id = runLink(association, target.entity(), row.fromId(), row.toId(), row.properties(), target.identity(), RelationshipTarget.LinkMode.CREATE, null);
                }
                done = target.withRelationshipId(mapper, item, id);
                linked.put(item, done);
            }
            written.set(row.position(), done);
        }
    }

    @SuppressWarnings("unchecked")
    private void writeDynamicRelationships() {
        GraphEntityMapper mapper = operations.mapper;
        BeanProperty<Object, Object> property = mapper.dynamicRelationshipsProperty(persistentEntity);
        if (property == null || !(property.get(entity) instanceof Map<?, ?> relationships) || relationships.isEmpty()) {
            return;
        }
        Object fromId = mapper.writeIdentity(persistentEntity, entity);
        Map<String, List<Object>> written = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<?, ?> entry : relationships.entrySet()) {
            String type = mapper.schemalessName(entry.getKey(), AbstractGraphRepositoryOperations.RELATIONSHIP_TYPE, persistentEntity);
            List<Object> savedTargets = new ArrayList<>();
            for (Object target : AbstractGraphRepositoryOperations.dynamicTargets(entry.getValue())) {
                if (target != null) {
                    Object savedTarget = saveDynamicTarget(type, target, fromId);
                    changed |= savedTarget != target;
                    savedTargets.add(savedTarget);
                }
            }
            written.put(type, savedTargets);
        }
        if (changed) {
            entity = AbstractGraphRepositoryOperations.withProperty((BeanProperty<T, Object>) (BeanProperty<?, ?>) property, entity,
                AbstractGraphRepositoryOperations.dynamicRelationshipsValue(mapper, persistentEntity, property, relationships, written));
        }
    }

    @SuppressWarnings("unchecked")
    private Object saveDynamicTarget(String type, Object target, @Nullable Object fromId) {
        if (target instanceof Map<?, ?>) {
            // A node of a label no entity maps reads as its properties, and it is already linked
            return target;
        }
        RuntimePersistentEntity<Object> targetEntity = (RuntimePersistentEntity<Object>) operations.resolveEntity(target.getClass());
        Object savedTarget = persister.save(targetEntity, target, persister.isNew(targetEntity, target));
        persister.run(operations.planDynamicLink(persistentEntity, targetEntity, type, fromId, operations.mapper.writeIdentity(targetEntity, savedTarget)));
        return savedTarget;
    }

    private void unlinkOthers(RuntimeAssociation<T> association, RuntimePersistentEntity<?> target, @Nullable Object fromId, @Nullable Object toId) {
        AbstractGraphRepositoryOperations.GraphQuery query = operations.planUnlinkOthers(association, persistentEntity, target, fromId, toId, created);
        if (query != null) {
            persister.run(query).records();
        }
    }

    private void unlinkOtherRelationships(RuntimeAssociation<T> association,
                                          RuntimePersistentEntity<?> target,
                                          RuntimePersistentProperty<?> relationshipIdentity,
                                          @Nullable Object fromId,
                                          @Nullable Object toId,
                                          @Nullable Object relationshipId) {
        AbstractGraphRepositoryOperations.GraphQuery query = operations.planUnlinkOtherRelationships(association, persistentEntity, target, relationshipIdentity, fromId, toId, relationshipId, created);
        if (query != null) {
            persister.run(query);
        }
    }

    private @Nullable Object runLink(RuntimeAssociation<T> association,
                                     RuntimePersistentEntity<?> target,
                                     @Nullable Object fromId,
                                     @Nullable Object toId,
                                     Map<String, Object> properties,
                                     @Nullable RuntimePersistentProperty<?> relationshipIdentity,
                                     RelationshipTarget.LinkMode mode,
                                     @Nullable Object relationshipId) {
        AbstractGraphRepositoryOperations.GraphQuery query = operations.planLink(association, persistentEntity, target, fromId, toId, properties, relationshipIdentity, mode, relationshipId);
        return RelationshipTarget.linkedRelationshipId(association, mode, persister.run(query).records());
    }
}
