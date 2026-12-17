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

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Projection;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.annotation.RelationshipProperties;
import io.micronaut.data.graph.model.GraphPath;
import io.micronaut.data.graph.model.GraphRelationship;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.graph.runtime.GraphEdge;
import io.micronaut.data.graph.runtime.GraphEntityMapper;
import io.micronaut.data.graph.runtime.GraphNode;
import io.micronaut.data.graph.runtime.GraphPathValue;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.data.graph.runtime.serde.GraphSerde;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import org.jspecify.annotations.Nullable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Maps {@link GraphRecord} query results into entities, relationship entities, paths, DTOs, and scalar values.
 *
 * @author graemerocher
 * @since 5.3.0
 */
final class GraphResultMapper {

    // Asked for every row of a relationship finder
    private static final ClassValue<Boolean> MAPPED_ENTITY = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return BeanIntrospector.SHARED.findIntrospection(type)
                .map(introspection -> introspection.hasStereotype(MappedEntity.class))
                .orElse(false);
        }
    };
    private static final ClassValue<Boolean> RELATIONSHIP_ENTITY = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return BeanIntrospector.SHARED.findIntrospection(type)
                .map(introspection -> introspection.hasStereotype(RelationshipProperties.class))
                .orElse(false);
        }
    };

    private final GraphEntityMapper mapper;
    private final GraphSerde graphSerde;
    private final Function<Class<?>, RuntimePersistentEntity<?>> entityResolver;
    private final PostLoadCallback postLoadCallback;

    GraphResultMapper(GraphEntityMapper mapper,
                      GraphSerde graphSerde,
                      Function<Class<?>, RuntimePersistentEntity<?>> entityResolver,
                      PostLoadCallback postLoadCallback) {
        this.mapper = mapper;
        this.graphSerde = graphSerde;
        this.entityResolver = entityResolver;
        this.postLoadCallback = postLoadCallback;
    }

    @SuppressWarnings("unchecked")
    <R> @Nullable R mapRecord(PreparedQuery<?, R> preparedQuery, GraphRecord record) {
        Object first = record.size() == 0 ? null : record.get(0);
        Argument<R> resultArgument = preparedQuery.getResultArgument();
        Class<R> resultType = preparedQuery.getResultType();
        if (resultType == Object[].class) {
            // Object[] rows are the values of the columns, in column order
            return (R) record.values().toArray();
        }
        if (preparedQuery.isDtoProjection()) {
            Map<String, Object> values = record.size() == 1 && first instanceof GraphNode node ? node.properties() : record.asMap();
            return readDto(projected(values, resultType, preparedQuery.getAnnotationMetadata()), resultType);
        }
        Class<?> nodeType = nodeType(resultArgument, preparedQuery.getRootEntity());
        return (R) mapValue(record, first, resultType, nodeType, targetNodeType(resultArgument, nodeType), preparedQuery.getAnnotationMetadata());
    }

    @Nullable Object mapValue(GraphRecord record,
                              @Nullable Object first,
                              Class<?> resultType,
                              Class<?> nodeType,
                              Class<?> targetNodeType,
                              AnnotationMetadata annotationMetadata) {
        if (resultType == GraphRecord.class) {
            return record;
        }
        if (GraphPath.class.isAssignableFrom(resultType)) {
            GraphPathValue path = firstValue(record, GraphPathValue.class);
            return path == null ? null : mapper.readPath(path, nodeType);
        }
        if (GraphRelationship.class.isAssignableFrom(resultType)) {
            return mapRelationship(record, nodeType, targetNodeType);
        }
        if (first instanceof GraphEdge edge && isRelationshipEntity(resultType)) {
            // A relationship finder returning the relationship entity, whose target node is the far end of the pattern
            GraphNode to = record.get(CypherQueryBuilder.RELATIONSHIP_TO) instanceof GraphNode node ? node : null;
            return readRelationshipEntity(entityResolver.apply(resultType), edge, to, annotationMetadata);
        }
        if (first instanceof GraphNode node) {
            return mapNode(record, node, resultType, annotationMetadata);
        }
        if (first instanceof GraphPathValue path) {
            return mapper.readPath(path, nodeType);
        }
        if (resultType == Map.class && record.size() > 1) {
            return record.asMap();
        }
        return mapper.convert(first, Argument.of(resultType));
    }

    <T> T readEntity(RuntimePersistentEntity<T> entity, GraphRecord record, AnnotationMetadata annotationMetadata) {
        Object first = record.get(CypherQueryBuilder.ROOT);
        if (!(first instanceof GraphNode)) {
            first = record.size() == 0 ? null : record.get(0);
        }
        if (!(first instanceof GraphNode node)) {
            throw new DataAccessException("Expected a node for entity [" + entity.getName() + "], found: " + first);
        }
        return readEntity(entity, node, record, annotationMetadata);
    }

    private @Nullable Object mapRelationship(GraphRecord record, Class<?> nodeType, Class<?> targetNodeType) {
        GraphEdge edge = record.get(CypherQueryBuilder.PATH_RELATIONSHIP) instanceof GraphEdge e ? e : firstValue(record, GraphEdge.class);
        if (edge == null) {
            return null;
        }
        GraphNode from = record.get(CypherQueryBuilder.RELATIONSHIP_FROM) instanceof GraphNode node ? node : null;
        GraphNode to = record.get(CypherQueryBuilder.RELATIONSHIP_TO) instanceof GraphNode node ? node : null;
        if (from == null || to == null) {
            throw new DataAccessException("A query returning relationships must also return their start and end nodes as columns f and t");
        }
        return mapper.readRelationship(edge, from, to, nodeType, targetNodeType);
    }

    private Object mapNode(GraphRecord record, GraphNode node, Class<?> resultType, AnnotationMetadata annotationMetadata) {
        if (resultType != Object.class && isEntity(resultType)) {
            // The most specific entity of the result type, with the relationships the row fetched
            Class<?> entityType = mapper.nodeEntityType(node, resultType);
            if (entityType != null) {
                return readEntity(entityResolver.apply(entityType), node, record, annotationMetadata);
            }
        }
        return mapper.readNodeAs(node, resultType);
    }

    private <T> T readEntity(RuntimePersistentEntity<T> entity, GraphNode node, GraphRecord record, AnnotationMetadata annotationMetadata) {
        T instance = mapper.readNode(entity, node, record);
        return postLoadCallback.onPostLoad(instance, entity, annotationMetadata);
    }

    private static boolean isEntity(Class<?> type) {
        return MAPPED_ENTITY.get(type);
    }

    private <T> T readRelationshipEntity(RuntimePersistentEntity<T> entity, GraphEdge edge, @Nullable GraphNode to, AnnotationMetadata annotationMetadata) {
        return postLoadCallback.onPostLoad(mapper.readRelationshipEntity(entity, edge, to), entity, annotationMetadata);
    }

    private static boolean isRelationshipEntity(Class<?> type) {
        return RELATIONSHIP_ENTITY.get(type);
    }

    private static Class<?> targetNodeType(Argument<?> resultArgument, Class<?> nodeType) {
        Argument<?>[] typeParameters = resultArgument.getTypeParameters();
        if (GraphRelationship.class.isAssignableFrom(resultArgument.getType()) && typeParameters.length > 1) {
            return typeParameters[1].getType();
        }
        return nodeType;
    }

    private static Class<?> nodeType(Argument<?> resultArgument, Class<?> rootEntity) {
        Argument<?>[] typeParameters = resultArgument.getTypeParameters();
        if (typeParameters.length > 0) {
            return typeParameters[0].getType();
        }
        return rootEntity;
    }

    private static <V> @Nullable V firstValue(GraphRecord record, Class<V> type) {
        for (Object value : record.values()) {
            if (type.isInstance(value)) {
                return type.cast(value);
            }
        }
        return null;
    }

    private <R> R readDto(Map<String, Object> values, Class<R> type) {
        return graphSerde.read(type, values);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> projected(Map<String, Object> values, Class<?> type, AnnotationMetadata annotationMetadata) {
        Optional<BeanIntrospection<Object>> introspection = BeanIntrospector.SHARED.findIntrospection((Class<Object>) type);
        if (introspection.isEmpty()) {
            return values;
        }
        Iterator<String> methodProjections = annotationMetadata.getAnnotationValuesByType(Projection.class).stream()
            .flatMap(projection -> projection.stringValue().stream())
            .iterator();
        Map<String, Object> projected = null;
        for (BeanProperty<Object, Object> property : introspection.get().getBeanProperties()) {
            String projection = property.stringValue(Projection.class).orElse(null);
            if (projection == null && methodProjections.hasNext()) {
                projection = methodProjections.next();
            }
            if (projection != null && !projection.equals(property.getName()) && values.containsKey(projection) && !values.containsKey(property.getName())) {
                if (projected == null) {
                    projected = new LinkedHashMap<>(values);
                }
                projected.put(property.getName(), values.get(projection));
            }
        }
        return projected == null ? values : projected;
    }

    @FunctionalInterface
    interface PostLoadCallback {

        <T> T onPostLoad(T instance, RuntimePersistentEntity<T> entity, AnnotationMetadata annotationMetadata);
    }
}
