/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.processor.visitors;

import io.micronaut.core.annotation.AnnotationClassValue;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.AnnotationValue;
import io.micronaut.core.annotation.Creator;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.Duplicated;
import io.micronaut.data.annotation.EmbeddedNaming;
import io.micronaut.data.annotation.FlatEntity;
import io.micronaut.data.annotation.Index;
import io.micronaut.data.annotation.Indexes;
import io.micronaut.data.annotation.InferredRelation;
import io.micronaut.data.annotation.InstantiateWithDefaultConstructor;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.JsonView;
import io.micronaut.data.annotation.JsonViewGenerated;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.Sharded;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.annotation.search.Language;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.SearchIndexSettings;
import io.micronaut.data.annotation.search.SearchMapping;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.annotation.sql.JoinColumn;
import io.micronaut.data.annotation.sql.JoinColumns;
import io.micronaut.data.exceptions.MappingException;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils;
import io.micronaut.data.model.search.TextSearchSupport;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import io.micronaut.data.processor.model.SourcePersistentEntity;
import io.micronaut.data.processor.model.SourcePersistentProperty;
import io.micronaut.data.processor.visitors.finders.TypeUtils;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.ConstructorElement;
import io.micronaut.inject.ast.Element;
import io.micronaut.inject.ast.ElementQuery;
import io.micronaut.inject.ast.MethodElement;
import io.micronaut.inject.ast.ParameterElement;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.inject.processing.ProcessingException;
import io.micronaut.inject.visitor.ElementPostponedToNextRoundException;
import io.micronaut.inject.visitor.TypeElementVisitor;
import io.micronaut.inject.visitor.VisitorContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static io.micronaut.data.processor.visitors.Utils.getConfiguredDataConverters;
import static io.micronaut.data.processor.visitors.Utils.getConfiguredDataTypes;

/**
 * A {@link TypeElementVisitor} that pre-computes mappings to columns based on the configured naming strategy.
 *
 * @author graemerocher
 * @since 1.0.0
 */
public class MappedEntityVisitor implements TypeElementVisitor<MappedEntity, Object> {
    /**
     * The position of the visitor.
     */
    public static final int POSITION = 100;

    private static final String JAVA_POSTPONE_EXCEPTION = "io.micronaut.annotation.processing.PostponeToNextRoundException";
    private static final String JSON_VIEW_ANNOTATION = "io.micronaut.data.annotation.JsonView";
    private static final String JSON_SUB_VIEW_ANNOTATION = "io.micronaut.data.annotation.JsonSubView";
    private static final String JSON_CREATOR_ANNOTATION = "com.fasterxml.jackson.annotation.JsonCreator";
    private static final String JACKSON3_JSON_CREATOR_ANNOTATION = "tools.jackson.annotation.JsonCreator";
    private static final String JSON_PROPERTY_ANNOTATION = "com.fasterxml.jackson.annotation.JsonProperty";
    private static final String SERDE_CONFIG_ANNOTATION = "io.micronaut.serde.config.annotation.SerdeConfig";
    private static final String JSON_VIEW_ID = "_id";
    private static final String PROPERTY = "property";
    private static final String EMBEDDED_NAMING_STRATEGY = "micronaut.data.embedded.naming.strategy";
    private static final String CONVERTER = "converter";
    private static final String LEGACY = "LEGACY";

    private final Map<String, SourcePersistentEntity> entityMap = new HashMap<>(50);
    /**
     * Whether this visitor visits entities and embeddables as their own elements, rather than resolving
     * them for a repository; see {@link #resolveJsonCreatorConflictForRepository(ClassElement, SourcePersistentEntity)}.
     */
    private final boolean visitsOwnElements;
    private final Function<ClassElement, SourcePersistentEntity> entityResolver = new Function<>() {
        @Override
        public SourcePersistentEntity apply(ClassElement classElement) {
            return entityMap.computeIfAbsent(classElement.getName(), s -> new SourcePersistentEntity(classElement, this));
        }
    };

    /**
     * Visitor for entities and embeddables visited as their own elements.
     */
    public MappedEntityVisitor() {
        this(true);
    }

    /**
     * @param visitsOwnElements whether this visitor visits entities and embeddables as their own elements,
     *                          rather than resolving them for a repository
     */
    MappedEntityVisitor(boolean visitsOwnElements) {
        this.visitsOwnElements = visitsOwnElements;
    }

    @Override
    public int getOrder() {
        // higher priority than the default
        return POSITION;
    }

    @Override
    public VisitorKind getVisitorKind() {
        return VisitorKind.ISOLATING;
    }

    @Override
    public void visitClass(ClassElement element, VisitorContext context) {
        SourcePersistentEntity entity = entityResolver.apply(element);
        if (visitsOwnElements) {
            resolveJsonCreatorConflict(element, entity);
        } else {
            resolveJsonCreatorConflictForRepository(element, entity);
        }
        Map<String, DataType> dataTypes = getConfiguredDataTypes(element);
        Map<String, String> dataConverters = getConfiguredDataConverters(element);
        boolean legacyEmbeddedNaming = isLegacyEmbeddedNaming(element, context);

        List<SourcePersistentProperty> properties = entity.getPersistentProperties();

        final List<AnnotationValue<Index>> indexes = properties.stream()
                .flatMap(prop -> prop.findAnnotation(Index.class).stream())
                .toList();

        if (!indexes.isEmpty()) {
           element.annotate(Indexes.class, builder -> builder.values(indexes.toArray(new AnnotationValue[]{})));
        }

        for (PersistentProperty property : properties) {
            computeMappingDefaults(property, dataTypes, dataConverters, context, legacyEmbeddedNaming);
        }
        if (entity.hasIdentity()) {
            SourcePersistentProperty identity = entity.getIdentity();
            computeMappingDefaults(identity, dataTypes, dataConverters, context, legacyEmbeddedNaming);
            if (entity.hasAnnotation(JSON_VIEW_ANNOTATION)) {
                handleJsonViewIdentity(identity);
            }
        }
        if (entity.hasCompositeIdentity()) {
            for (SourcePersistentProperty compositeIdentity : entity.getCompositeIdentity()) {
                computeMappingDefaults(compositeIdentity, dataTypes, dataConverters, context, legacyEmbeddedNaming);
            }
        }
        if (entity.hasVersion()) {
            computeMappingDefaults(entity.getVersion(), dataTypes, dataConverters, context, legacyEmbeddedNaming);
        }

        GeneratedETagUtils.synthesizeColumnTransformer(entity, properties);
        if (visitsOwnElements) {
            validateSearchFields(entity, properties);
            validateSearchJson(element, entity, properties);
        }

        if (entity.hasAnnotation(JSON_VIEW_ANNOTATION) || entity.hasAnnotation(JSON_SUB_VIEW_ANNOTATION)) {
            validateJsonView(entity, context);
        }
        validateDistribution(entity, context);
        if (isFlat(element, entity)) {
            element.annotate(FlatEntity.class);
        }
    }

    /**
     * Whether every column of the entity maps onto a property the driver returns with a typed getter, so that the
     * SQL runtimes can read it by ordinal without resolving the mapping per column; see {@link FlatEntity}. Decided
     * after the mapping defaults are computed, since those fix the data type of every property.
     *
     * @param element The entity
     * @param entity  The source persistent entity
     * @return Whether the entity is flat
     */
    private static boolean isFlat(ClassElement element, SourcePersistentEntity entity) {
        if (entity.hasCompositeIdentity()) {
            // Read as a map of its values
            return false;
        }
        List<SourcePersistentProperty> candidates = new ArrayList<>();
        if (entity.hasIdentity()) {
            candidates.add(entity.getIdentity());
        }
        if (entity.hasVersion()) {
            candidates.add(entity.getVersion());
        }
        candidates.addAll(entity.getPersistentProperties());
        Set<String> constructorArguments = constructorArguments(element, candidates);
        if (constructorArguments == null) {
            return false;
        }
        for (SourcePersistentProperty property : candidates) {
            if (!isFlatProperty(entity, property, constructorArguments.contains(property.getName()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * The names of the constructor arguments the bean introspection instantiates the entity with.
     *
     * @return The names, or {@code null} when the lookup is postponed to a later round, in which case the entity
     * keeps the general mapper rather than postponing the element, which would leave the repositories of this
     * round half processed
     */
    @Nullable
    private static Set<String> constructorArguments(ClassElement element, List<SourcePersistentProperty> candidates) {
        if (element.hasAnnotation(InstantiateWithDefaultConstructor.class)) {
            return Set.of();
        }
        try {
            if (element.isRecord()) {
                // The introspection instantiates a record through its @Creator when it declares one, else through
                // the canonical constructor, which takes every component; the components are known without
                // inspecting the record's methods, which a signature naming a type generated later would postpone
                MethodElement creator = element.getEnclosedElements(ElementQuery.CONSTRUCTORS.annotated(metadata -> metadata.hasAnnotation(Creator.class))).stream()
                    .findFirst()
                    .map(MethodElement.class::cast)
                    .orElseGet(() -> element.getEnclosedElements(ElementQuery.ALL_METHODS.onlyStatic().annotated(metadata -> metadata.hasAnnotation(Creator.class))).stream()
                        .findFirst()
                        .orElse(null));
                if (creator == null) {
                    return candidates.stream().map(SourcePersistentProperty::getName).collect(Collectors.toSet());
                }
                return Arrays.stream(creator.getParameters()).map(ParameterElement::getName).collect(Collectors.toSet());
            }
            return element.getPrimaryConstructor()
                .map(constructor -> Arrays.stream(constructor.getParameters()).map(ParameterElement::getName).collect(Collectors.toSet()))
                .orElse(Set.of());
        } catch (RuntimeException e) {
            if (isPostponement(e)) {
                return null;
            }
            throw e;
        }
    }

    /**
     * Whether a property is read by a typed getter, or is one neither mapper sets.
     *
     * @param entity              The entity
     * @param property            The property
     * @param constructorArgument Whether the property is a constructor argument
     * @return Whether the property keeps the entity flat
     */
    private static boolean isFlatProperty(SourcePersistentEntity entity, SourcePersistentProperty property, boolean constructorArgument) {
        // The converter is read from the element, where computeMappingDefaults records the one it resolved
        // from @TypeDef or the configured data converters; the source property cached the member before that
        String converter = property.getPropertyElement().stringValue(MappedProperty.class, CONVERTER).orElse(null);
        if (property instanceof Association || (converter != null && !converter.equals(Object.class.getName()))) {
            return false;
        }
        if (!constructorArgument && property.getPropertyElement().isReadOnly()) {
            // The general mapper sets the identity and the version through a copy of the entity; neither mapper
            // sets any other such property
            return !isIdentityOrVersion(entity, property);
        }
        DataType dataType = property.getAnnotationMetadata().enumValue(MappedProperty.class, "type", DataType.class)
            .orElseGet(property::getDataType);
        return hasTypedGetter(dataType);
    }

    private static boolean isIdentityOrVersion(SourcePersistentEntity entity, SourcePersistentProperty property) {
        return (entity.hasIdentity() && property == entity.getIdentity()) || (entity.hasVersion() && property == entity.getVersion());
    }

    /**
     * @return Whether the data type is read with a typed {@code java.sql.ResultSet} getter rather than
     * {@code getObject}, the set the flat entity mapper of the JDBC runtime reads
     */
    private static boolean hasTypedGetter(DataType dataType) {
        return switch (dataType) {
            case STRING, LONG, INTEGER, SHORT, BYTE, DOUBLE, FLOAT, BOOLEAN, BIGDECIMAL, BYTE_ARRAY,
                 TIMESTAMP, DATE, TIME, UUID, CHARACTER -> true;
            default -> false;
        };
    }

    private void validateDistribution(SourcePersistentEntity entity, VisitorContext context) {
        if (!entity.hasAnnotation(Sharded.class) && !entity.hasAnnotation(Duplicated.class)) {
            return;
        }
        SourcePersistentEntity parent = entity.stringValue(Sharded.class, "parent")
            .filter(parentName -> !"void".equals(parentName))
            .flatMap(context::getClassElement)
            .map(entityResolver)
            .orElse(null);
        try {
            SqlSchemaUtils.validateTableDistribution(entity, parent);
        } catch (MappingException e) {
            throw new ProcessingException(entity.getClassElement(), e.getMessage());
        }
    }

    /**
     * Rejects a {@link SearchField} the search stores cannot index, so the mistake is reported at compile time
     * rather than as a database type error at the first search: every search field is indexed as analysed text,
     * so it must be a text property of a {@link Searchable} entity.
     *
     * @param entity     The entity or embeddable
     * @param properties Its persistent properties, with their mapping defaults computed
     */
    private static void validateSearchFields(SourcePersistentEntity entity, List<SourcePersistentProperty> properties) {
        SourcePersistentProperty languageProperty = null;
        for (SourcePersistentProperty property : properties) {
            if (property.hasAnnotation(Language.class)) {
                validateLanguageProperty(entity, property, languageProperty);
                languageProperty = property;
            }
            if (TextSearchSupport.isSearchField(property.getAnnotationMetadata())) {
                validateSearchField(entity, property);
            }
        }
    }

    private static void validateLanguageProperty(SourcePersistentEntity entity, SourcePersistentProperty property,
                                                 @Nullable SourcePersistentProperty previous) {
        if (!entity.hasAnnotation(Searchable.class)) {
            throw new ProcessingException(property.getPropertyElement(), "@Language property [" + property.getName() + "] of ["
                + entity.getName() + "] requires @Searchable on the entity");
        }
        if (property instanceof Association || property.getDataType() != DataType.STRING) {
            throw new ProcessingException(property.getPropertyElement(), "@Language property [" + property.getName() + "] of ["
                + entity.getName() + "] must be a String property, but its type is " + property.getTypeName());
        }
        if (previous != null) {
            throw new ProcessingException(property.getPropertyElement(), "Entity [" + entity.getName()
                + "] may declare at most one @Language property, found both [" + previous.getName() + "] and [" + property.getName() + "]");
        }
    }

    private static void validateSearchField(SourcePersistentEntity entity, SourcePersistentProperty property) {
        if (!entity.hasAnnotation(Searchable.class)) {
            throw new ProcessingException(property.getPropertyElement(), "@SearchField property [" + property.getName() + "] of ["
                + entity.getName() + "] is never searched: annotate the entity with @Searchable, or remove @SearchField");
        }
        if (property instanceof Association || property.getDataType() != DataType.STRING) {
            throw new ProcessingException(property.getPropertyElement(), "@SearchField property [" + property.getName() + "] of ["
                + entity.getName() + "] must be a text property, such as a String, because search fields are indexed as text, but its type is "
                + property.getTypeName());
        }
    }

    /**
     * Rejects {@link SearchIndexSettings} and {@link SearchMapping} values that are not one JSON object, which the
     * document stores would only report when the index is created.
     *
     * @param element    The entity or embeddable
     * @param entity     The source persistent entity
     * @param properties Its persistent properties
     */
    private static void validateSearchJson(ClassElement element, SourcePersistentEntity entity, List<SourcePersistentProperty> properties) {
        entity.stringValue(SearchIndexSettings.class)
            .ifPresent(json -> requireJsonObject(element, json, "@SearchIndexSettings of [" + entity.getName() + "]"));
        List<SourcePersistentProperty> mapped = new ArrayList<>(properties);
        if (entity.hasIdentity()) {
            mapped.add(entity.getIdentity());
        }
        for (SourcePersistentProperty property : mapped) {
            property.stringValue(SearchMapping.class)
                .ifPresent(json -> requireJsonObject(property.getPropertyElement(), json,
                    "@SearchMapping of property [" + property.getName() + "] of [" + entity.getName() + "]"));
        }
    }

    private static void requireJsonObject(Element element, String json, String what) {
        if (json.isBlank()) {
            throw new ProcessingException(element, "The " + what + " must not be blank");
        }
        String error = JsonObjectSyntax.objectError(json);
        if (error != null) {
            throw new ProcessingException(element, "The " + what + " must be one JSON object: " + error);
        }
    }

    /**
     * Jackson's {@code @JsonCreator} is mapped to {@link io.micronaut.core.annotation.Creator}, which makes it the
     * single creator exposed by the bean introspection. When its arguments are not persistent properties (a value
     * object built from one JSON value, see issue #3752) the introspection creator cannot be used to instantiate
     * the type from the persisted columns. The type is then instantiated with its no-argument constructor and
     * populated through setters, which is recorded with {@link InstantiateWithDefaultConstructor}; when that is not
     * possible compilation fails with a description of the conflict instead of a mapping error at runtime.
     *
     * @param element The entity or embeddable
     * @param entity  The source persistent entity
     */
    private void resolveJsonCreatorConflict(ClassElement element, SourcePersistentEntity entity) {
        MethodElement creator = element.getPrimaryConstructor().orElse(null);
        if (creator == null || !isJsonCreator(creator)) {
            return;
        }
        List<String> unmappedArguments = new ArrayList<>();
        for (ParameterElement parameter : creator.getParameters()) {
            if (entity.getPropertyByName(parameter.getName()) == null) {
                unmappedArguments.add(parameter.getName());
            }
        }
        if (unmappedArguments.isEmpty()) {
            return;
        }
        // getPersistentPropertyNames() and getPropertyByName() are backed by the same map, which also holds the
        // identity, the composite identity components and the version, so both checks above and here see the very
        // same definition of "persistent property"
        List<String> readOnlyProperties = new ArrayList<>();
        for (String propertyName : entity.getPersistentPropertyNames()) {
            SourcePersistentProperty property = entity.getPropertyByName(propertyName);
            if (property != null && property.getPropertyElement().isReadOnly()) {
                readOnlyProperties.add(propertyName);
            }
        }
        boolean hasDefaultConstructor = element.getDefaultConstructor().isPresent();
        if (hasDefaultConstructor && readOnlyProperties.isEmpty()) {
            element.annotate(InstantiateWithDefaultConstructor.class);
            return;
        }
        List<String> reasons = new ArrayList<>(2);
        if (!hasDefaultConstructor) {
            reasons.add("there is no accessible no-argument constructor");
        }
        if (!readOnlyProperties.isEmpty()) {
            reasons.add("the properties " + readOnlyProperties + " cannot be set after construction");
        }
        throw new ProcessingException(creator, "@JsonCreator " + describeCreator(element, creator)
            + " is the bean introspection creator of [" + element.getName() + "] but its argument(s) " + unmappedArguments
            + " are not persistent properties, so Micronaut Data cannot instantiate the type from the persisted columns, and "
            + String.join(" and ", reasons)
            + ". Either add a no-argument constructor and setters for all persistent properties, "
            + "or remove @JsonCreator and use a custom Serde deserializer (@Serdeable.Deserializable(using = ...)).");
    }

    /**
     * Resolves the {@code @JsonCreator} conflict of an entity or embeddable that a repository resolves.
     * A type compiled into a dependency is never visited as its own element in this compilation, so it is
     * checked here. Looking up the creator of a record inspects its static methods, and a static method
     * whose signature names a type generated later in this compilation postpones the lookup to the next
     * round. Such a type is part of this compilation and its own visit checks it, so the check is skipped
     * here instead of postponing the repository, whose bean definition is written in the current round.
     *
     * @param element The entity or embeddable
     * @param entity  The source persistent entity
     */
    private void resolveJsonCreatorConflictForRepository(ClassElement element, SourcePersistentEntity entity) {
        try {
            resolveJsonCreatorConflict(element, entity);
        } catch (RuntimeException e) {
            if (!isPostponement(e)) {
                throw e;
            }
        }
    }

    /**
     * @param e The exception a lookup threw
     * @return Whether it postpones the element to a later round
     */
    static boolean isPostponement(RuntimeException e) {
        if (e instanceof ElementPostponedToNextRoundException) {
            return true;
        }
        // the Java processor's PostponeToNextRoundException is not on this module's classpath,
        // so resolve it through the loader of the thrown exception
        try {
            return Class.forName(JAVA_POSTPONE_EXCEPTION, false, e.getClass().getClassLoader()).isInstance(e);
        } catch (ClassNotFoundException | LinkageError _) {
            return false;
        }
    }

    private static boolean isJsonCreator(MethodElement element) {
        return element.hasAnnotation(JSON_CREATOR_ANNOTATION) || element.hasAnnotation(JACKSON3_JSON_CREATOR_ANNOTATION);
    }

    private static String describeCreator(ClassElement element, MethodElement creator) {
        String name = creator instanceof ConstructorElement ? element.getSimpleName() : element.getSimpleName() + "." + creator.getName();
        return name + "(" + Arrays.stream(creator.getParameters())
            .map(parameter -> parameter.getType().getSimpleName() + " " + parameter.getName())
            .collect(Collectors.joining(", ")) + ")";
    }

    private void computeMappingDefaults(
            PersistentProperty property,
            Map<String, DataType> dataTypes,
            Map<String, String> dataConverters,
            VisitorContext context,
            boolean legacyEmbeddedNaming) {

        AnnotationMetadata annotationMetadata = property.getAnnotationMetadata();
        SourcePersistentProperty spp = (SourcePersistentProperty) property;
        PropertyElement propertyElement = spp.getPropertyElement();

        boolean isRelation = propertyElement.hasStereotype(Relation.class);
        if (!isRelation && propertyElement.hasStereotype(InferredRelation.class)) {
            ClassElement propertyType = propertyElement.getGenericType();
            if (propertyType.isArray()) {
                // The target of an association is read from the type argument of a collection
                context.fail("A relationship cannot be an array, use a collection instead: " + propertyElement.getName(), propertyElement);
                return;
            }
            Relation.Kind inferredKind = propertyType.isAssignable(Iterable.class)
                ? Relation.Kind.ONE_TO_MANY
                : Relation.Kind.MANY_TO_ONE;
            propertyElement = (PropertyElement) propertyElement.annotate(Relation.class, builder -> builder.value(inferredKind));
            isRelation = true;
        }

        DataType dataType = annotationMetadata.getValue(TypeDef.class, "type", DataType.class)
                .orElse(null);
        String converter = annotationMetadata.stringValue(MappedProperty.class, CONVERTER)
                .orElseGet(() -> annotationMetadata.stringValue(TypeDef.class, CONVERTER).orElse(null));
        if (Objects.equals(converter, Object.class.getName())) {
            converter = null;
        }
        if (converter == null) {
            ClassElement type = propertyElement.getGenericType();
            converter = TypeUtils.resolveDataConverter(type, dataConverters);
        }
        if (converter != null) {
            if (isRelation) {
                throw new ProcessingException(propertyElement, "Relation cannot have converter specified");
            }
            ClassElement persistedClassFromConverter = getPersistedClassFromConverter(converter, context);
            if (persistedClassFromConverter != null) {
                propertyElement.annotate(MappedProperty.class, builder -> {
                    builder.member("converterPersistedType", new AnnotationClassValue<>(persistedClassFromConverter.getCanonicalName()));
                });
            }
            if (dataType == null) {
                dataType = getDataTypeFromConverter(propertyElement.getGenericType(), converter, dataTypes, context);
                if (dataType == null) {
                    throw new ProcessingException(propertyElement, "Cannot recognize proper data type. Please use @TypeDef to specify one");
                }
            }
        } else {
            if (dataType == null && spp.getType().isEnum()) {
                if (spp.getOwner().getAnnotationMetadata().hasAnnotation("javax.persistence.Entity")
                        || spp.getOwner().getAnnotationMetadata().hasAnnotation("jakarta.persistence.Entity")) {
                    // JPA enums have default ORDINAL mapping for enums
                    dataType = DataType.INTEGER;
                }
            }

            if (dataType == null) {
                ClassElement type = propertyElement.getGenericType();
                dataType = TypeUtils.resolveDataType(type, dataTypes);
            }
        }

        if (dataType == DataType.ENTITY && !isRelation) {
            propertyElement = (PropertyElement) propertyElement.annotate(Relation.class, builder ->
                builder.value(Relation.Kind.MANY_TO_ONE)
            );
        } else if (isRelation) {
            Relation.Kind kind = propertyElement.enumValue(Relation.class, Relation.Kind.class).orElse(Relation.Kind.MANY_TO_ONE);
            if (kind == Relation.Kind.EMBEDDED || kind == Relation.Kind.MANY_TO_ONE) {
                if (propertyElement.stringValue(Relation.class, "mappedBy").isPresent()) {
                    throw new ProcessingException(propertyElement, "Relation " + kind + " doesn't support 'mappedBy'.");
                }
            }
            if (legacyEmbeddedNaming && kind == Relation.Kind.EMBEDDED) {
                propertyElement.annotate(EmbeddedNaming.class, builder -> builder.value(EmbeddedNaming.Strategy.LEGACY));
            }
        }

        if (dataType != DataType.OBJECT) {
            DataType finalDataType = dataType;
            propertyElement.annotate(MappedProperty.class, builder -> builder.member("type", finalDataType));
        }
        if (converter != null) {
            String finalConverter = converter;
            propertyElement.annotate(MappedProperty.class, builder -> builder.member(CONVERTER, new AnnotationClassValue<>(finalConverter)));
        }
        if (isRelation) {
            useJoinColumnNameIfSet(annotationMetadata, propertyElement);
        }
    }

    private boolean isLegacyEmbeddedNaming(ClassElement element, VisitorContext context) {
        Optional<String> configuredStrategy = Optional.ofNullable(context.getOptions().get(EMBEDDED_NAMING_STRATEGY))
            .or(() -> Optional.ofNullable(System.getProperty(EMBEDDED_NAMING_STRATEGY)));
        if (configuredStrategy.isEmpty()) {
            return false;
        }
        String strategy = configuredStrategy.get();
        if (LEGACY.equalsIgnoreCase(strategy)) {
            return true;
        }
        if ("STANDARD".equalsIgnoreCase(strategy)) {
            return false;
        }
        throw new ProcessingException(element, "Invalid value for '" + EMBEDDED_NAMING_STRATEGY + "': " + strategy + ". Supported values are LEGACY and STANDARD.");
    }

    /**
     * Validate JSON view or JSON subview entity definition.
     * The validation includes that if {@code @JsonView(entity=)} is specified, all defined
     * properties must exist on the corresponding entity class.
     *
     * @param entity The entity
     * @param context context
     */
    private void validateJsonView(SourcePersistentEntity entity, VisitorContext context) {
        String entityName = entity.stringValue(JsonView.class, "entity")
            .orElse(entity.stringValue(JsonSubView.class, "entity").orElse(null));

        if (entityName != null) {
            Optional<ClassElement> entityTypeOptional = context.getClassElement(entityName);
            if (entityTypeOptional.isPresent()) {
                ClassElement entityType = entityTypeOptional.get();
                if (entity.hasIdentity()) {
                    validateJsonViewProperty(entity.getIdentity(), entityType);
                }
                for (SourcePersistentProperty property : entity.getPersistentProperties()) {
                    validateJsonViewProperty(property, entityType);
                }
                validateJsonViewHiddenFields(entity, entityType);
            }
        }
    }

    /**
     * Validates that the hidden fields of a JSON view are properties of the defined entity.
     *
     * @param entity The JSON view
     * @param entityType The type of the defined entity
     */
    private void validateJsonViewHiddenFields(SourcePersistentEntity entity, ClassElement entityType) {
        String[] hidden = entity.hasAnnotation(JsonView.class) ? entity.stringValues(JsonView.class, "hidden") : entity.stringValues(JsonSubView.class, "hidden");
        for (String hiddenPropertyName : hidden) {
            if (entityType.findField(hiddenPropertyName).isEmpty()) {
                throw new ProcessingException(entity.getClassElement(), "Json View hidden field " + hiddenPropertyName + " doesn't exist in the defined entity class " + entityType.getSimpleName());
            }
        }
    }

    /**
     * Validates that a JSON view property corresponds to a property in the defined entity.
     * If a property has {@code @MappedProperty} or is embedded, the verification is skipped.
     *
     * @param property The property
     * @param entityType The type of the defined entity
     */
    private void validateJsonViewProperty(SourcePersistentProperty property, ClassElement entityType) {
        if (property.getAnnotationMetadata().hasAnnotation(JsonViewGenerated.class)) {
            boolean hasPath = property.getAnnotationMetadata().stringValue(JsonViewGenerated.class, "path").isPresent();
            boolean hasSql = property.getAnnotationMetadata().stringValue(JsonViewGenerated.class, "sql").isPresent();
            if (hasPath == hasSql) {
                throw new ProcessingException(property.getPropertyElement(), "Json View generated field " + property.getName() + " must specify exactly one of path or sql");
            }
            return;
        }
        if (property.getDataType() == DataType.OBJECT
                || property.getAnnotationMetadata().stringValue(MappedProperty.class).isPresent()
                || (property instanceof Association association && association.getKind() == Relation.Kind.EMBEDDED)
        ) {
            return;
        }
        if (entityType.findField(property.getName()).isEmpty()) {
            throw new ProcessingException(property.getPropertyElement(), "Json View property " + property.getName() + " doesn't exist in the defined entity class " + entityType.getSimpleName());
        }
    }

    @Nullable
    private DataType getDataTypeFromConverter(ClassElement type, String converter, Map<String, DataType> dataTypes, VisitorContext context) {
        ClassElement classElement = context.getClassElement(converter).orElseThrow(IllegalStateException::new);
        ClassElement genericType = classElement.getGenericType();

        Map<String, ClassElement> typeArguments = genericType.getTypeArguments(AttributeConverter.class.getName());
        if (typeArguments.isEmpty()) {
            typeArguments = genericType.getTypeArguments("javax.persistence.AttributeConverter");
        }
        if (typeArguments.isEmpty()) {
            typeArguments = genericType.getTypeArguments("jakarta.persistence.AttributeConverter");
        }
        ClassElement entityElement = typeArguments.get("X");
        if (entityElement != null) {
            Optional<DataType> explicitType = entityElement.getValue(TypeDef.class, "type", DataType.class);
            if (explicitType.isPresent()) {
                return explicitType.get();
            }
        }
        Optional<DataType> explicitType = type.getValue(TypeDef.class, "type", DataType.class);
        if (explicitType.isPresent()) {
            return explicitType.get();
        }
        ClassElement dataTypeClassElement = typeArguments.get("Y");
        if (dataTypeClassElement != null) {
            DataType dataType = TypeUtils.resolveDataType(dataTypeClassElement, dataTypes);
            if (dataType == DataType.OBJECT) {
                dataType = null;
            }
            return dataType;
        }
        return null;
    }

    @Nullable
    private ClassElement getPersistedClassFromConverter(String converter, VisitorContext context) {
        ClassElement classElement = context.getClassElement(converter).orElseThrow(IllegalStateException::new);
        ClassElement genericType = classElement.getGenericType();

        Map<String, ClassElement> typeArguments = genericType.getTypeArguments(AttributeConverter.class.getName());
        if (typeArguments.isEmpty()) {
            typeArguments = genericType.getTypeArguments("javax.persistence.AttributeConverter");
        }
        if (typeArguments.isEmpty()) {
            typeArguments = genericType.getTypeArguments("jakarta.persistence.AttributeConverter");
        }
        return typeArguments.get("Y");
    }

    /**
     * If property is association and has JoinColumn annotation, we want to use MappedProperty from JoinColumn name
     * or else query builder will attempt to join with association id which might not be correct join column.
     *
     * @param annotationMetadata the annotation metadata
     * @param propertyElement the property element
     */
    private void useJoinColumnNameIfSet(AnnotationMetadata annotationMetadata, PropertyElement propertyElement) {
        String mappedPropertyValue = annotationMetadata.stringValue(MappedProperty.class, AnnotationMetadata.VALUE_MEMBER).orElse(null);
        // We do this only if MappedProperty value does not have explicitly set value
        if (mappedPropertyValue != null) {
            return;
        }
        AnnotationValue<JoinColumns> joinColumnsAnnotationValue = annotationMetadata.getAnnotation(JoinColumns.class);
        // and if JoinColumn is set
        if (joinColumnsAnnotationValue == null) {
            return;
        }
        List<AnnotationValue<JoinColumn>> joinColumnsAnnotationValueAnnotations = joinColumnsAnnotationValue.getAnnotations(AnnotationMetadata.VALUE_MEMBER);
        if (joinColumnsAnnotationValueAnnotations.size() != 1) {
            // Set MappedProperty value only if just one JoinColumn configured
            return;
        }
        AnnotationValue<JoinColumn> joinColumnAnnotationValue = joinColumnsAnnotationValueAnnotations.get(0);
        String joinColumnName = joinColumnAnnotationValue.stringValue("name").orElse(null);
        if (StringUtils.isNotEmpty(joinColumnName)) {
            propertyElement.annotate(MappedProperty.class, builder -> builder.member(AnnotationMetadata.VALUE_MEMBER, joinColumnName));
        }
    }

    /**
     * An identity field for Oracle duality Json View has to be '_id' so we are verifying and configuring it here.
     *
     * @param identity the identity field
     */
    private void handleJsonViewIdentity(SourcePersistentProperty identity) {
        PropertyElement identityPropertyElement = identity.getPropertyElement();
        String jsonPropertyIdName = identity.stringValue(JSON_PROPERTY_ANNOTATION).orElse(null);
        if (jsonPropertyIdName != null && !jsonPropertyIdName.equals(JSON_VIEW_ID)) {
            throw new ProcessingException(identity, "@JsonView identity @JsonProperty value cannot be set to value different than '" + JSON_VIEW_ID + "'");
        }
        String serdeConfigPropertyIdName = identity.stringValue(SERDE_CONFIG_ANNOTATION, PROPERTY).orElse(null);
        if (serdeConfigPropertyIdName == null) {
            identityPropertyElement.annotate(SERDE_CONFIG_ANNOTATION, builder -> builder.member(PROPERTY, JSON_VIEW_ID));
        } else if (!serdeConfigPropertyIdName.equals(JSON_VIEW_ID)) {
            throw new ProcessingException(identity, "@JsonView identity @SerdeConfig property cannot be set to value different than '" + JSON_VIEW_ID + "'");
        }
    }

}
