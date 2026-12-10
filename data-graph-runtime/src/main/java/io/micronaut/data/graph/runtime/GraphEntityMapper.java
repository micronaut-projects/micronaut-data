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
package io.micronaut.data.graph.runtime;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.util.SupplierUtil;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.graph.annotation.DynamicAttributes;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.model.GraphEntities;
import io.micronaut.data.graph.runtime.serde.GraphSerde;
import io.micronaut.data.graph.model.GraphPath;
import io.micronaut.data.graph.model.GraphRelationship;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Maps between entities and the values read from or written to a graph database.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class GraphEntityMapper {

    private static final int MAX_CACHED_LABEL_SETS = 1024;

    private static final String DYNAMIC_ATTRIBUTE = "Dynamic attribute";

    // Asked for every node read as a requested type
    private static final ClassValue<Boolean> NODE_ENTITY = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return BeanIntrospector.SHARED.findIntrospection(type)
                .map(introspection -> introspection.hasStereotype(Node.class))
                .orElse(false);
        }
    };

    private final RuntimeEntityRegistry entityRegistry;
    private final ConversionService conversionService;
    private final Function<Object, Object> encoder;

    private final GraphSerde serde;

    private final BiFunction<RuntimePersistentEntity<Object>, Object, Object> postLoad;

    private final Map<Set<String>, Optional<Class<?>>> entitiesByLabels = new ConcurrentHashMap<>();

    private final Map<String, Schemaless> schemaless = new ConcurrentHashMap<>();

    private final Supplier<Map<String, List<Class<?>>>> entitiesByDeclaredLabel = SupplierUtil.memoized(this::indexDeclaredLabels);

    /**
     * @param entityRegistry    The entity registry
     * @param conversionService The conversion service
     * @param encoder           Encodes a Java value into a value the database accepts
     * @param serde             Reads entities with Micronaut Serialization
     */
    public GraphEntityMapper(RuntimeEntityRegistry entityRegistry,
                             ConversionService conversionService,
                             Function<Object, Object> encoder,
                             GraphSerde serde) {
        this(entityRegistry, conversionService, encoder, serde, (entity, instance) -> instance);
    }

    /**
     * @param entityRegistry    The entity registry
     * @param conversionService The conversion service
     * @param encoder           Encodes a Java value into a value the database accepts
     * @param serde             Reads entities with Micronaut Serialization
     * @param postLoad          Triggers the post-load event of an entity read from a node by
     *                          {@link #readNodeAs(GraphNode, Class)}, returning the possibly replaced instance
     */
    public GraphEntityMapper(RuntimeEntityRegistry entityRegistry,
                             ConversionService conversionService,
                             Function<Object, Object> encoder,
                             GraphSerde serde,
                             BiFunction<RuntimePersistentEntity<Object>, Object, Object> postLoad) {
        this.entityRegistry = entityRegistry;
        this.conversionService = conversionService;
        this.encoder = encoder;
        this.serde = serde;
        this.postLoad = postLoad;
    }

    /**
     * @param type The entity type
     * @param <T>  The entity type
     * @return The runtime entity
     */
    public <T> RuntimePersistentEntity<T> getEntity(Class<T> type) {
        return entityRegistry.getEntity(type);
    }

    /**
     * Reads an entity from a node, populating fetched relationships from the {@code j_<association>} columns of the row.
     *
     * @param entity The entity
     * @param node   The node
     * @param row    The row holding fetched relationships, or null
     * @param <T>    The entity type
     * @return The entity instance
     */
    public <T> T readNode(RuntimePersistentEntity<T> entity, GraphNode node, @Nullable GraphRecord row) {
        BeanProperty<Object, Object> relationshipsProperty = schemaless(entity).relationships();
        if (relationshipsProperty != null && row != null && row.has(CypherQueryBuilder.DYNAMIC_RELATIONSHIPS_COLUMN)) {
            // The targets are read here, by their labels, and reach the deserializer as entities
            return serde.readNode(entity, node, row, Map.of(relationshipsProperty.getName(), dynamicRelationships(row)), this::readSchemaless);
        }
        return serde.readNode(entity, node, row, Map.of(), this::readSchemaless);
    }

    /**
     * Schemaless data lives outside the declared properties of a node: it is read here and added to what the
     * deserializer sees under the names of its holder properties.
     */
    private Map<String, @Nullable Object> readSchemaless(RuntimePersistentEntity<?> entity, GraphNode node) {
        Schemaless schemaless = schemaless(entity);
        if (!schemaless.present()) {
            return Map.of();
        }
        Map<String, @Nullable Object> values = new LinkedHashMap<>();
        if (schemaless.attributes() != null) {
            values.put(schemaless.attributes().getName(), undeclaredProperties(schemaless, node));
        }
        if (schemaless.labels() != null) {
            values.put(schemaless.labels().getName(), extraLabels(entity, node));
        }
        return values;
    }

    private static Map<String, Object> undeclaredProperties(Schemaless schemaless, GraphNode node) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        node.properties().forEach((name, value) -> {
            if (!schemaless.declared().contains(name)) {
                attributes.put(name, value);
            }
        });
        return attributes;
    }

    private static List<String> extraLabels(RuntimePersistentEntity<?> entity, GraphNode node) {
        List<String> labels = new ArrayList<>(node.labels());
        labels.removeAll(GraphEntities.labels(entity));
        return labels;
    }

    private Map<String, List<Object>> dynamicRelationships(GraphRecord row) {
        Map<String, List<Object>> relationships = new LinkedHashMap<>();
        if (row.get(CypherQueryBuilder.DYNAMIC_RELATIONSHIPS_COLUMN) instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item instanceof Map<?, ?> map && map.get(CypherQueryBuilder.NODE_KEY) instanceof GraphNode target
                    && map.get(CypherQueryBuilder.DYNAMIC_TYPE_KEY) != null) {
                    String type = map.get(CypherQueryBuilder.DYNAMIC_TYPE_KEY).toString();
                    relationships.computeIfAbsent(type, k -> new ArrayList<>()).add(readNodeAs(target, Object.class));
                }
            }
        }
        return relationships;
    }

    /**
     * The property holding relationships of undeclared types, annotated with
     * {@link io.micronaut.data.graph.annotation.DynamicRelationships}.
     *
     * @param entity The entity
     * @return The property, or null if the entity has none
     */
    public @Nullable BeanProperty<Object, Object> dynamicRelationshipsProperty(RuntimePersistentEntity<?> entity) {
        return schemaless(entity).relationships();
    }

    /**
     * The labels of an instance beyond those its entity declares, held by its
     * {@link io.micronaut.data.graph.annotation.Labels} property.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The labels, empty if none
     */
    public <T> List<String> dynamicLabels(RuntimePersistentEntity<T> entity, T instance) {
        BeanProperty<Object, Object> labelsProperty = schemaless(entity).labels();
        if (labelsProperty == null) {
            return List.of();
        }
        Object labels = labelsProperty.get(instance);
        if (!(labels instanceof Iterable<?> iterable)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        List<String> declared = GraphEntities.labels(entity);
        for (Object label : iterable) {
            if (label != null && !declared.contains(label.toString())) {
                String name = requireName(label.toString(), "Label", entity);
                requireOwnLabel(entity, name);
                result.add(name);
            }
        }
        return result;
    }

    /**
     * Rejects a dynamic label that another {@code @Node} entity declares: the node would carry the label of that
     * entity, and its queries and repository would find it. The labels of the entity's own supertypes and subtypes
     * are allowed.
     */
    private void requireOwnLabel(RuntimePersistentEntity<?> entity, String label) {
        List<Class<?>> owners = entitiesByDeclaredLabel.get().get(label);
        if (owners == null) {
            return;
        }
        Class<?> type = entity.getIntrospection().getBeanType();
        for (Class<?> owner : owners) {
            if (!owner.isAssignableFrom(type) && !type.isAssignableFrom(owner)) {
                throw new DataAccessException("Label [" + label + "] of [" + entity.getSimpleName() + "] cannot be stored: it is a label of the @Node entity ["
                    + owner.getSimpleName() + "], whose queries would find the node");
            }
        }
    }

    private Map<String, List<Class<?>>> indexDeclaredLabels() {
        Map<String, List<Class<?>>> byLabel = new HashMap<>();
        for (BeanIntrospection<Object> introspection : BeanIntrospector.SHARED.findIntrospections(Node.class)) {
            Class<Object> type = introspection.getBeanType();
            for (String label : GraphEntities.labels(getEntity(type))) {
                byLabel.computeIfAbsent(label, k -> new ArrayList<>()).add(type);
            }
        }
        Map<String, List<Class<?>>> index = new HashMap<>();
        byLabel.forEach((label, types) -> index.put(label, List.copyOf(types)));
        return Map.copyOf(index);
    }

    /**
     * Checks a name supplied at runtime, through a schemaless map or a label set, before it is
     * quoted into a query.
     *
     * @param name   The name
     * @param what   What the name is, for the message
     * @param entity The entity
     * @return The name
     */
    private static String requireName(String name, String what, RuntimePersistentEntity<?> entity) {
        try {
            return GraphEntities.requireName(name);
        } catch (IllegalArgumentException e) {
            throw new DataAccessException(what + " [" + name + "] of [" + entity.getSimpleName() + "] cannot be stored: " + e.getMessage(), e);
        }
    }

    /**
     * The name of a key of a schemaless map, which becomes a property name or relationship type: a null key would be
     * stored as {@code null}.
     *
     * @param key    The key
     * @param what   What the key names, for the message
     * @param entity The entity
     * @return The name
     */
    public String schemalessName(@Nullable Object key, String what, RuntimePersistentEntity<?> entity) {
        if (key == null) {
            throw new DataAccessException(what + " of [" + entity.getSimpleName() + "] cannot be stored: its name is null");
        }
        return key instanceof CharSequence name ? name.toString() : (String) Objects.requireNonNull(convert(key, Argument.STRING));
    }

    private static boolean isSchemalessHolder(RuntimePersistentProperty<?> property) {
        return GraphEntities.isSchemalessHolder(property);
    }

    private Schemaless schemaless(RuntimePersistentEntity<?> entity) {
        return schemaless.computeIfAbsent(entity.getName(), name -> {
            BeanProperty<Object, Object> attributes = null;
            BeanProperty<Object, Object> labels = null;
            for (BeanProperty<?, Object> property : entity.getIntrospection().getBeanProperties()) {
                if (property.hasAnnotation(DynamicAttributes.class)) {
                    attributes = (BeanProperty<Object, Object>) property;
                } else if (property.hasAnnotation(io.micronaut.data.graph.annotation.Labels.class)) {
                    labels = (BeanProperty<Object, Object>) property;
                }
            }
            Set<String> declared = declaredProperties(entity);
            PersistentProperty relationshipsProperty = GraphEntities.findDynamicRelationships(entity);
            BeanProperty<Object, Object> relationships = relationshipsProperty == null ? null
                : (BeanProperty<Object, Object>) entity.getIntrospection().getRequiredProperty(relationshipsProperty.getName(), Object.class);
            return new Schemaless(attributes, labels, relationships, declared);
        });
    }

    /**
     * The stored names of the properties an entity declares, which are not schemaless properties.
     */
    private static Set<String> declaredProperties(RuntimePersistentEntity<?> entity) {
        Set<String> declared = new HashSet<>();
        if (entity.hasIdentity()) {
            declared.add(entity.getIdentity().getPersistedName());
        }
        if (entity.hasVersion()) {
            declared.add(entity.getVersion().getPersistedName());
        }
        for (RuntimePersistentProperty<?> property : entity.getPersistentProperties()) {
            if (!isSchemalessHolder(property)) {
                declared.add(property.getPersistedName());
            }
        }
        return declared;
    }

    /**
     * Reads a relationship entity from a relationship and the node at its far end.
     *
     * @param entity The relationship entity
     * @param edge   The relationship
     * @param target The node at the far end
     * @param <T>    The entity type
     * @return The entity instance
     */
    public <T> T readRelationshipEntity(RuntimePersistentEntity<T> entity, GraphEdge edge, @Nullable GraphNode target) {
        return serde.readEdge(entity, edge, target, this::readSchemaless);
    }

    /**
     * Reads a node as an instance of the requested type, resolving the entity from the labels when the type is not an entity.
     *
     * @param node         The node
     * @param requiredType The type requested, or Object
     * @return The instance
     */
    public Object readNodeAs(GraphNode node, Class<?> requiredType) {
        if (requiredType == GraphNode.class) {
            return node;
        }
        Class<?> entityType = nodeEntityType(node, requiredType);
        if (entityType == null && !isNodeEntity(requiredType)) {
            // A type that is not an entity, such as that of a path without a node type, takes the entity of the labels
            entityType = findEntityByLabels(node.labels());
        }
        if (entityType != null) {
            RuntimePersistentEntity<Object> entity = (RuntimePersistentEntity<Object>) getEntity(entityType);
            return postLoad.apply(entity, readNode(entity, node, null));
        }
        if (requiredType == Object.class || requiredType == Map.class) {
            return node.properties();
        }
        if (isNodeEntity(requiredType)) {
            throw new DataAccessException("Node with labels " + node.labels() + " is not a " + requiredType.getSimpleName()
                + ". Restrict the relationships the query traverses, or declare the node type as Object.");
        }
        throw new DataAccessException("No @Node entity is mapped to labels " + node.labels());
    }

    /**
     * The entity to read a node as: the {@code @Node} entity its labels map to, when it is of the requested type,
     * or else the requested entity when the node carries its primary label.
     *
     * @param node         The node
     * @param requiredType The type requested, or Object
     * @return The entity type, or null if the node maps to no entity of the requested type
     */
    public @Nullable Class<?> nodeEntityType(GraphNode node, Class<?> requiredType) {
        Class<?> actual = findEntityByLabels(node.labels());
        if (actual != null && requiredType.isAssignableFrom(actual)) {
            // The most specific entity, such as a subtype of the one requested
            return actual;
        }
        if (requiredType != Object.class && isNodeEntity(requiredType)
            && !Modifier.isAbstract(requiredType.getModifiers())
            && node.labels().contains(GraphEntities.primaryLabel(getEntity(requiredType)))) {
            return requiredType;
        }
        return null;
    }

    /**
     * Reads a path, mapping each node to the node type of the path.
     *
     * @param path     The path
     * @param nodeType The node type
     * @return The path
     */
    public GraphPath<Object> readPath(GraphPathValue path, Class<?> nodeType) {
        Map<Object, Object> nodesById = new LinkedHashMap<>();
        List<Object> nodes = new ArrayList<>(path.nodes().size());
        for (GraphNode node : path.nodes()) {
            Object value = nodesById.computeIfAbsent(node.id(), id -> readNodeAs(node, nodeType));
            nodes.add(value);
        }
        List<GraphRelationship<?, ?>> relationships = new ArrayList<>(path.relationships().size());
        for (GraphEdge edge : path.relationships()) {
            Object start = nodesById.get(edge.startId());
            Object end = nodesById.get(edge.endId());
            if (start == null || end == null) {
                throw new DataAccessException("Relationship [" + edge.id() + "] connects nodes that are not part of the path");
            }
            relationships.add(GraphRelationship.of(edge.id(), edge.type(), start, end, edge.properties()));
        }
        return new GraphPath<>(nodes, relationships);
    }

    /**
     * Reads a relationship with the nodes at both ends.
     *
     * @param edge     The relationship
     * @param from     The start node
     * @param to       The end node
     * @param fromType The start node type
     * @param toType   The end node type
     * @return The relationship
     */
    public GraphRelationship<Object, Object> readRelationship(GraphEdge edge, GraphNode from, GraphNode to, Class<?> fromType, Class<?> toType) {
        return GraphRelationship.of(edge.id(), edge.type(), readNodeAs(from, fromType), readNodeAs(to, toType), edge.properties());
    }

    /**
     * Writes the stored properties of a node or relationship entity: every persistent property except associations and
     * a database-assigned identifier.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The stored values by stored name, in a stable order
     */
    public <T> Map<String, Object> writeProperties(RuntimePersistentEntity<T> entity, T instance) {
        Map<String, Object> values = new LinkedHashMap<>();
        RuntimePersistentProperty<T> identity = entity.hasIdentity() ? entity.getIdentity() : null;
        if (identity != null && !GraphEntities.isNativeId(identity)) {
            values.put(identity.getPersistedName(), writeValue(identity, identity.getProperty().get(instance)));
        }
        for (RuntimePersistentProperty<T> property : entity.getPersistentProperties()) {
            if (isSchemalessHolder(property)) {
                continue;
            }
            if (property instanceof Association association) {
                if (association.isEmbedded()) {
                    throw new DataAccessException("Embedded properties are not supported by graph repositories: " + entity.getSimpleName() + "." + property.getName());
                }
                continue;
            }
            values.put(property.getPersistedName(), writeValue(property, property.getProperty().get(instance)));
        }
        if (entity.hasVersion()) {
            RuntimePersistentProperty<T> version = entity.getVersion();
            values.put(version.getPersistedName(), writeValue(version, version.getProperty().get(instance)));
        }
        writeDynamicAttributes(entity, instance, values);
        return values;
    }

    /**
     * Adds the schemaless properties of an instance to its stored values. A key that names the identifier,
     * a declared property or a relationship is rejected: stored as a node property it would be dropped or
     * read back into the declared property.
     */
    private <T> void writeDynamicAttributes(RuntimePersistentEntity<T> entity, T instance, Map<String, Object> values) {
        Schemaless schemaless = schemaless(entity);
        BeanProperty<Object, Object> attributesProperty = schemaless.attributes();
        if (attributesProperty != null && attributesProperty.get(instance) instanceof Map<?, ?> attributes) {
            attributes.forEach((name, value) -> {
                // A null value is kept: it removes the property
                String key = schemalessName(name, DYNAMIC_ATTRIBUTE, entity);
                // Stored as a node property, a key that names the identifier, a declared property or a
                // relationship would be dropped or read back into the declared property
                if (schemaless.declared().contains(key) || values.containsKey(key)) {
                    throw declaredName(entity, key);
                }
                if (GraphEntities.LOCK_PROPERTY.equals(key)) {
                    throw new DataAccessException("Dynamic attribute [" + key + "] of [" + entity.getSimpleName() + "] has a name reserved for locking a node during versioned writes");
                }
                // The key becomes a property name in the query text, so it must be one that can be quoted
                values.put(requireName(key, DYNAMIC_ATTRIBUTE, entity), encode(value));
            });
        }
    }

    /**
     * Checks that no schemaless property of an instance has the name of a declared property, for databases that
     * store the schemaless properties apart from the declared ones, such as in a JSON column: read back, the
     * declared property would hide the schemaless one.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @throws DataAccessException if a schemaless property has the name of a declared property
     */
    public <T> void checkDynamicAttributes(RuntimePersistentEntity<T> entity, T instance) {
        Schemaless schemaless = schemaless(entity);
        BeanProperty<Object, Object> attributesProperty = schemaless.attributes();
        if (attributesProperty != null && attributesProperty.get(instance) instanceof Map<?, ?> attributes) {
            for (Object name : attributes.keySet()) {
                String key = schemalessName(name, DYNAMIC_ATTRIBUTE, entity);
                // By stored name, or by property name when the columns are named by a naming strategy
                RuntimePersistentProperty<T> property = entity.getPropertyByName(key);
                boolean identity = entity.getIdentity() != null && entity.getIdentity().getName().equals(key);
                if (schemaless.declared().contains(key) || identity || (property != null && !isSchemalessHolder(property))) {
                    throw declaredName(entity, key);
                }
            }
        }
    }

    private static DataAccessException declaredName(RuntimePersistentEntity<?> entity, String key) {
        return new DataAccessException("Dynamic attribute [" + key + "] of [" + entity.getSimpleName() + "] has the name of a declared property");
    }

    /**
     * Encodes the identifier of an entity for use as a query parameter.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The encoded identifier, or null if not set
     */
    public <T> @Nullable Object writeIdentity(RuntimePersistentEntity<T> entity, T instance) {
        RuntimePersistentProperty<T> identity = entity.hasIdentity() ? entity.getIdentity() : null;
        if (identity == null) {
            return null;
        }
        Object id = identity.getProperty().get(instance);
        if (id == null) {
            return null;
        }
        if (GraphEntities.isNativeId(identity)) {
            return id;
        }
        return writeValue(identity, id);
    }

    /**
     * Picks the identifier assigned by the database that matches the type of the identity.
     *
     * @param identity  The identity property
     * @param id        The identifier
     * @param numericId The numeric identifier, if the database has one besides {@code id}
     * @return The identifier to convert
     */
    public static @Nullable Object nativeId(RuntimePersistentProperty<?> identity, @Nullable Object id, @Nullable Long numericId) {
        return numericId != null && !CharSequence.class.isAssignableFrom(identity.getType()) ? numericId : id;
    }

    /**
     * Converts and encodes a property value for the database.
     *
     * @param property The property
     * @param value    The value
     * @return The encoded value
     */
    public @Nullable Object writeValue(RuntimePersistentProperty<?> property, @Nullable Object value) {
        return encode(persistedValue(property, value));
    }

    /**
     * Applies the converter of a property to a value, without encoding it for the database.
     *
     * @param property The property
     * @param value    The value
     * @return The persisted value
     */
    public @Nullable Object persistedValue(RuntimePersistentProperty<?> property, @Nullable Object value) {
        AttributeConverter<Object, Object> converter = property.getConverter();
        return converter == null ? value : converter.convertToPersistedValue(value, ConversionContext.of(property.getArgument()));
    }

    /**
     * Reads the identifier of an entity, without encoding it for the database.
     *
     * @param entity   The entity
     * @param instance The instance
     * @param <T>      The entity type
     * @return The identifier, or null if not set
     */
    public <T> @Nullable Object persistedIdentity(RuntimePersistentEntity<T> entity, T instance) {
        RuntimePersistentProperty<T> identity = entity.hasIdentity() ? entity.getIdentity() : null;
        if (identity == null) {
            return null;
        }
        Object id = identity.getProperty().get(instance);
        return id == null || GraphEntities.isNativeId(identity) ? id : persistedValue(identity, id);
    }

    /**
     * Encodes a value for the database.
     *
     * @param value The value
     * @return The encoded value
     */
    public @Nullable Object encode(@Nullable Object value) {
        return value == null ? null : encoder.apply(value);
    }

    /**
     * Converts a value read from the database into the type of a property.
     *
     * @param property The property
     * @param value    The value
     * @return The converted value
     */
    public @Nullable Object readValue(RuntimePersistentProperty<?> property, @Nullable Object value) {
        AttributeConverter<Object, Object> converter = property.getConverter();
        if (converter != null) {
            // The driver's value, such as a Long, becomes the type the converter persists, such as an Integer
            Object persisted = property.getAnnotationMetadata()
                .classValue(MappedProperty.class, "converterPersistedType")
                .map(type -> value == null ? null : convert(value, Argument.of(type)))
                .orElse(value);
            return converter.convertToEntityValue(persisted, ConversionContext.of(property.getArgument()));
        }
        return convert(value, property.getArgument());
    }

    /**
     * Converts a value read from the database into a type.
     *
     * @param value    The value
     * @param argument The target type
     * @return The converted value
     */
    public @Nullable Object convert(@Nullable Object value, Argument<?> argument) {
        if (value == null) {
            return null;
        }
        if (argument.getType().isInstance(value) && argument.getTypeParameters().length == 0) {
            return value;
        }
        // The data conversion service converts between the temporal types the databases return and those of entities
        Optional<?> converted = conversionService.convert(value, argument);
        if (converted.isPresent()) {
            return converted.get();
        }
        throw new DataAccessException("Cannot convert value [" + value + "] of type " + value.getClass().getName() + " to " + argument.getTypeName());
    }

    private static boolean isNodeEntity(Class<?> type) {
        return NODE_ENTITY.get(type);
    }

    /**
     * Finds the entity mapped to the labels of a node: the entity that declares the most of them, and among those
     * the one that declares exactly them, then the one whose declared labels the node all carries.
     *
     * @param labels The labels of the node
     * @return The entity, or null if no entity declares any of the labels
     */
    private @Nullable Class<?> findEntityByLabels(Collection<String> labels) {
        // Labels have no order
        Set<String> key = Set.copyOf(labels);
        if (entitiesByLabels.size() < MAX_CACHED_LABEL_SETS || entitiesByLabels.containsKey(key)) {
            return entitiesByLabels.computeIfAbsent(key, this::lookupEntity).orElse(null);
        }
        // Dynamic labels can produce many combinations: look the rest up without caching them
        return lookupEntity(key).orElse(null);
    }

    private Optional<Class<?>> lookupEntity(Set<String> labels) {
        LabelMatch best = null;
        for (BeanIntrospection<Object> introspection : BeanIntrospector.SHARED.findIntrospections(Node.class)) {
            Class<Object> type = introspection.getBeanType();
            if (Modifier.isAbstract(type.getModifiers())) {
                // A node is read as an entity that can be instantiated
                continue;
            }
            LabelMatch match = LabelMatch.of(type, GraphEntities.labels(getEntity(type)), labels);
            if (match != null && (best == null || LabelMatch.ORDER.compare(match, best) > 0)) {
                best = match;
            }
        }
        return best == null ? Optional.empty() : Optional.of(best.type());
    }

    /**
     * How well the labels of an entity match the labels of a node: the most labels in common, then exactly the
     * labels of the node, then all of the labels of the entity, then its primary label, then the fewest labels.
     *
     * @param type        The entity type
     * @param common      The number of labels the entity declares that the node carries
     * @param exact       Whether the entity declares exactly the labels of the node
     * @param allDeclared Whether the node carries every label the entity declares
     * @param primary     Whether the node carries the primary label of the entity
     * @param declared    The number of labels the entity declares
     */
    private record LabelMatch(Class<?> type, int common, boolean exact, boolean allDeclared, boolean primary, int declared) {
        private static final Comparator<LabelMatch> ORDER = Comparator.comparingInt(LabelMatch::common)
            .thenComparing(LabelMatch::exact)
            .thenComparing(LabelMatch::allDeclared)
            .thenComparing(LabelMatch::primary)
            .thenComparing(Comparator.comparingInt(LabelMatch::declared).reversed());

        /**
         * @param type     The entity type
         * @param declared The labels the entity declares
         * @param labels   The labels of the node
         * @return The match, or null if the node carries none of the labels of the entity
         */
        static @Nullable LabelMatch of(Class<?> type, List<String> declared, Set<String> labels) {
            int common = (int) declared.stream().filter(labels::contains).count();
            if (common == 0) {
                return null;
            }
            return new LabelMatch(type, common, common == declared.size() && declared.size() == labels.size(),
                common == declared.size(), labels.contains(declared.get(0)), declared.size());
        }
    }

    /**
     * The schemaless properties of an entity.
     *
     * @param attributes    The property holding schemaless properties, or null
     * @param labels        The property holding dynamic labels, or null
     * @param relationships The property holding dynamic relationships, or null
     * @param declared      The stored names of the declared properties
     */
    private record Schemaless(@Nullable BeanProperty<Object, Object> attributes,
                              @Nullable BeanProperty<Object, Object> labels,
                              @Nullable BeanProperty<Object, Object> relationships,
                              Set<String> declared) {

        boolean present() {
            return attributes != null || labels != null;
        }
    }
}
