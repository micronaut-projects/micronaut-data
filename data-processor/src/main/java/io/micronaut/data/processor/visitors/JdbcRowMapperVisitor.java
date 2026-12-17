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
package io.micronaut.data.processor.visitors;

import io.micronaut.core.annotation.Creator;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.naming.NameUtils;
import io.micronaut.data.annotation.InstantiateWithDefaultConstructor;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.sql.JoinColumns;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.model.Association;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Embedded;
import io.micronaut.data.model.naming.NamingStrategy;
import io.micronaut.data.model.PersistentEntityUtils;
import io.micronaut.data.model.PersistentProperty;
import io.micronaut.data.processor.model.SourceAssociation;
import io.micronaut.data.processor.model.SourcePersistentEntity;
import io.micronaut.data.processor.model.SourcePersistentProperty;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.ElementQuery;
import io.micronaut.inject.ast.Element;
import io.micronaut.inject.ast.FieldElement;
import io.micronaut.inject.ast.MemberElement;
import io.micronaut.inject.ast.MethodElement;
import io.micronaut.inject.ast.ParameterElement;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.annotation.processing.visitor.JavaNativeElement;
import io.micronaut.inject.processing.ProcessingException;
import io.micronaut.inject.visitor.TypeElementVisitor;
import io.micronaut.inject.visitor.VisitorContext;
import io.micronaut.sourcegen.generator.SourceGenerator;
import io.micronaut.sourcegen.generator.SourceGenerators;
import io.micronaut.sourcegen.model.ClassDef;
import io.micronaut.sourcegen.model.ClassTypeDef;
import io.micronaut.sourcegen.model.ExpressionDef;
import io.micronaut.sourcegen.model.MethodDef;
import io.micronaut.sourcegen.model.StatementDef;
import io.micronaut.sourcegen.model.TypeDef;
import io.micronaut.sourcegen.model.VariableDef;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.AnnotationMirror;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Generates {@code <Entity>$JdbcRowMapper} for every {@link MappedEntity}: an implementation of
 * {@code io.micronaut.data.jdbc.mapper.GeneratedRowMapper} that reads one row of a {@link ResultSet} into the
 * entity with the typed getters by column index, written by the Sourcegen generator registered for the language
 * being compiled. The mapper is registered as a Micronaut service of that interface, which is how
 * {@code GeneratedRowMappers} finds it at runtime and how a native image knows to include it.
 *
 * <p>The columns are the ones a query returning the entity without joins selects, as
 * {@link PersistentEntityUtils#traversePersistentProperties} lists them: the identity, the version, the persistent
 * properties, the leaves of embedded values and the identity of single ended associations, named by the entity's
 * naming strategy. Each column is read into a typed local, then the objects are built innermost first: through the
 * creator the bean introspection uses when it has parameters, through setters otherwise. The values and the
 * null handling are those of the flat entity mapper of {@code data-jdbc}, which is the mapper that delegates to
 * the generated class: a value the getter does not return in the property type (an enum, a java.time type) goes
 * through the conversion service, a property with an attribute converter is read in its persisted type and
 * converted by the converter with the property's conversion context, a JSON column is read by the query's JSON
 * column reader, a SQL NULL read for a primitive leaves the property at its initial value, a
 * non-null constructor argument fails, an association target whose identity is null is null, and a nullable
 * embedded value without a single column value is null.</p>
 *
 * <p>Generation is on for Java entities whenever data-jdbc is on the compile classpath; the processor option
 * {@value #OPTION_ENABLED} set to {@code false} turns it off, and {@value #OPTION_REPORT} set to {@code true}
 * reports every entity no mapper is generated for. A failure while generating a mapper is a warning and the
 * entity keeps the runtime mappers; the option is the escape hatch should a generated source itself not
 * compile.</p>
 *
 * <p>No mapper is generated for an entity the runtime cannot read exactly that
 * way: a composite identity, a property type without a typed read (which includes arrays and custom types the
 * conversion service converts), an attribute converter that reads the result set itself or persists such a type,
 * a JSON column with an attribute converter, a join column override, an identity or version that cannot be set,
 * a constructor argument that is not a persistent property, a property written through its field, a type, creator
 * or setter the generated class cannot reach from the entity's package, an abstract type to instantiate, an
 * association target with a composite identity, or a creator or setter declaring a checked exception. Such entities
 * keep the flat or the general mapper at runtime, as do Kotlin entities compiled through KAPT.</p>
 *
 * @since 5.3.0
 */
@Internal
public final class JdbcRowMapperVisitor implements TypeElementVisitor<MappedEntity, Object> {

    static final String SUFFIX = "$JdbcRowMapper";
    /**
     * The processor option that turns the generation off ({@code false}).
     */
    static final String OPTION_ENABLED = "micronaut.data.jdbc.generatedRowMappers";
    /**
     * The processor option that reports every entity no mapper is generated for, with the reason ({@code true}).
     */
    static final String OPTION_REPORT = "micronaut.data.jdbc.generatedRowMappers.report";
    static final String MAPPER_INTERFACE = "io.micronaut.data.jdbc.mapper.GeneratedRowMapper";
    static final String SUPPORT = "io.micronaut.data.jdbc.mapper.GeneratedRowMapperSupport";

    private static final ClassTypeDef MAPPER_TYPE = ClassTypeDef.of(MAPPER_INTERFACE);
    private static final ClassTypeDef SUPPORT_TYPE = ClassTypeDef.of(SUPPORT);
    private static final ClassTypeDef RESULT_SET = ClassTypeDef.of(ResultSet.class);
    private static final ClassTypeDef SQL_EXCEPTION = ClassTypeDef.of(SQLException.class);
    private static final ClassTypeDef DATA_ACCESS_EXCEPTION = ClassTypeDef.of(DataAccessException.class);
    private static final ClassTypeDef CONVERSION_SERVICE = ClassTypeDef.of(ConversionService.class);
    private static final ClassTypeDef CONTEXT_TYPE = ClassTypeDef.of("io.micronaut.data.jdbc.mapper.GeneratedRowMapperContext");
    private static final String NO_MAPPER = "No JDBC row mapper generated for ";
    private static final String KOTLIN_METADATA = "kotlin.Metadata";
    private static final String GET_TIMESTAMP = "getTimestamp";
    private static final String RESULT_READER_CONVERTER = "io.micronaut.data.model.runtime.convert.ResultReaderAttributeConverter";
    private static final ClassTypeDef BIG_DECIMAL = ClassTypeDef.of(BigDecimal.class);
    private static final ClassTypeDef TIMESTAMP = ClassTypeDef.of(Timestamp.class);
    private static final ClassTypeDef DATE = ClassTypeDef.of(java.sql.Date.class);
    private static final ClassTypeDef TIME = ClassTypeDef.of(java.sql.Time.class);

    private final Map<String, SourcePersistentEntity> entities = new HashMap<>();
    private final Function<ClassElement, SourcePersistentEntity> entityResolver = this::resolveEntity;

    @Override
    public VisitorKind getVisitorKind() {
        return VisitorKind.ISOLATING;
    }

    @Override
    public Set<String> getSupportedAnnotationNames() {
        return Set.of(MappedEntity.class.getName());
    }

    @Override
    public Set<String> getSupportedOptions() {
        return Set.of(OPTION_ENABLED, OPTION_REPORT);
    }

    @Override
    public int getOrder() {
        // Visitors run in descending order: after MappedEntityVisitor, whose mapping defaults (the converter and
        // the data type of every property) the model reads from the elements
        return MappedEntityVisitor.POSITION - 1;
    }

    @Override
    public void visitClass(ClassElement element, VisitorContext context) {
        if (element.isAbstract() || element.isInterface() || element.isEnum() || !element.hasAnnotation(MappedEntity.class)) {
            return;
        }
        if (context.getLanguage() != VisitorContext.Language.JAVA || isKotlin(element)) {
            // Only the Java generator's rendering of the model is tested; Kotlin needs a KSP test before it is
            // enabled, and KAPT compiles a Kotlin entity's Java stub with the Java processors
            return;
        }
        Map<String, String> options = context.getOptions();
        if ("false".equalsIgnoreCase(options.get(OPTION_ENABLED))) {
            return;
        }
        if (context.getClassElement(MAPPER_INTERFACE).isEmpty()) {
            // Only a project with data-jdbc on its classpath can use the mapper
            return;
        }
        SourceGenerator sourceGenerator = sourceGenerator(context);
        if (sourceGenerator == null) {
            return;
        }
        boolean report = "true".equalsIgnoreCase(options.get(OPTION_REPORT));
        try {
            SourcePersistentEntity entity = entityResolver.apply(element);
            Model model = Model.of(entity, context, report);
            if (model == null) {
                return;
            }
            String name = element.getName() + SUFFIX;
            write(sourceGenerator, generate(name, element, model), context, element);
            context.visitServiceDescriptor(MAPPER_INTERFACE, name, element);
        } catch (RuntimeException e) {
            if (isPostponement(e)) {
                // A lookup that names a type generated later in this compilation: the entity keeps the runtime
                // mappers rather than postponing the element, which would leave the repositories of this round
                // half processed
                if (report) {
                    context.info(NO_MAPPER + element.getName() + ": a type it refers to is generated later in this compilation. Rows are mapped at runtime.", element);
                }
                return;
            }
            // The mapper is an optimization: a failure to generate it must not fail the build
            context.warn(NO_MAPPER + element.getName() + ": " + e + ". Rows are mapped at runtime.", element);
        }
    }

    private SourcePersistentEntity resolveEntity(ClassElement classElement) {
        return entities.computeIfAbsent(classElement.getName(), n -> new SourcePersistentEntity(classElement, entityResolver));
    }

    private static boolean isPostponement(RuntimeException e) {
        return MappedEntityVisitor.isPostponement(e);
    }

    /**
     * Writes the class through the context rather than {@code SourceGenerator.write(ObjectDef, VisitorContext, ...)}:
     * since Sourcegen 2.2.4 that overload annotates the type with {@code @GeneratedSource}, which only compiles
     * when {@code micronaut-sourcegen-annotations} is on the project's compile classpath, and a project using
     * data-jdbc need not have it. The two-argument form exists in every Sourcegen version and adds nothing.
     */
    private static void write(SourceGenerator sourceGenerator, ClassDef classDef, VisitorContext context, ClassElement element) {
        context.visitGeneratedSourceFile(classDef.getPackageName(), classDef.getSimpleName(), element)
            .ifPresent(file -> {
                try {
                    file.write(writer -> sourceGenerator.write(classDef, writer));
                } catch (IOException e) {
                    throw new ProcessingException(element, "Failed to generate '" + classDef.getName() + "': " + e.getMessage(), e);
                }
            });
    }

    /**
     * @return The Sourcegen generator of the language being compiled, or {@code null} when there is none or
     * Sourcegen is not on the classpath the visitor is loaded from (the Groovy compiler loads visitors from the
     * compile classpath, where a processor's own dependencies need not be)
     */
    @Nullable
    private static SourceGenerator sourceGenerator(VisitorContext context) {
        try {
            for (SourceGenerator generator : SourceGenerators.getAll()) {
                // The bytecode generator advertises the language too, but writes class files and rejects a Writer
                if (generator.getLanguage() == context.getLanguage() && !generator.getClass().getName().contains(".bytecode.")) {
                    return generator;
                }
            }
            return null;
        } catch (NoClassDefFoundError _) {
            return null;
        }
    }

    private static ClassDef generate(String name, ClassElement element, Model model) {
        ClassTypeDef entityType = ClassTypeDef.of(element);
        List<ExpressionDef> columns = new ArrayList<>(model.leaves.size());
        List<ExpressionDef> paths = new ArrayList<>(model.leaves.size());
        for (Leaf leaf : model.leaves) {
            columns.add(ExpressionDef.constant(leaf.column()));
            paths.add(ExpressionDef.constant(leaf.path()));
        }
        return ClassDef.builder(name)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(TypeDef.parameterized(MAPPER_TYPE, entityType))
            .addMethod(MethodDef.constructor()
                .addModifiers(Modifier.PUBLIC)
                .build((aThis, params) -> aThis.superRef().invokeSuperConstructor()))
            .addMethod(MethodDef.builder("entityType")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .returns(TypeDef.parameterized(ClassTypeDef.of(Class.class), entityType))
                .build((aThis, params) -> ExpressionDef.constant(entityType).returning()))
            .addMethod(MethodDef.builder("columnNames")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .returns(TypeDef.STRING.array())
                .build((aThis, params) -> TypeDef.STRING.array().instantiate(columns).returning()))
            .addMethod(MethodDef.builder("propertyPaths")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .returns(TypeDef.STRING.array())
                .build((aThis, params) -> TypeDef.STRING.array().instantiate(paths).returning()))
            .addMethod(MethodDef.builder("map")
                .addModifiers(Modifier.PUBLIC)
                .overrides()
                .returns(TypeDef.OBJECT)
                .addParameter("rs", RESULT_SET)
                .addParameter("columns", TypeDef.Primitive.INT.array())
                .addParameter("context", CONTEXT_TYPE)
                .addThrows(SQL_EXCEPTION)
                .build((aThis, params) -> new Body(params.get(0), params.get(1), params.get(2), model.packageName).build(model.root)))
            .build();
    }

    private static Read getter(String name, TypeDef type) {
        return new Read(type, (rs, c, ctx, i) -> rs.invoke(name, type, c));
    }

    private static Read support(String name, Class<?> type) {
        ClassTypeDef typeDef = ClassTypeDef.of(type);
        return new Read(typeDef, (rs, c, ctx, i) -> SUPPORT_TYPE.invokeStatic(name, typeDef, rs, c));
    }

    private static ExpressionDef conversionService(VariableDef context) {
        return context.invoke("conversionService", CONVERSION_SERVICE);
    }

    /**
     * {@code GeneratedRowMapperSupport.convert(rs.getX(c), Type.class, context.conversionService())}: a value the
     * getter does not return in the property type, converted as the general mapper converts it, through the
     * conversion service; a single read of the column.
     */
    private static Read converted(String getter, TypeDef getterType, ClassTypeDef type) {
        return new Read(type, (rs, c, ctx, i) -> ctx.invoke("convert", TypeDef.OBJECT, ExpressionDef.constant(i), rs.invoke(getter, getterType, c)).cast(type));
    }

    /**
     * What the general mapper hands an attribute converter: the index reader's dynamic read for the data type,
     * which the persisted type plays no part in, and which is {@code null} for a SQL NULL whatever the type (the
     * reader checks {@code wasNull} after a primitive getter). A query with a join falls back to that mapper, so
     * the two must agree.
     *
     * @return The read, or {@code null} for a data type the general mapper reads through a conversion
     */
    @Nullable
    private static Read persistedRead(DataType dataType) {
        return switch (dataType) {
            case STRING -> getter("getString", TypeDef.STRING);
            case LONG -> support("readLong", Long.class);
            case INTEGER -> support("readInteger", Integer.class);
            case SHORT -> support("readShort", Short.class);
            case BYTE -> support("readByte", Byte.class);
            case DOUBLE -> support("readDouble", Double.class);
            case FLOAT -> support("readFloat", Float.class);
            case BOOLEAN -> support("readBoolean", Boolean.class);
            case CHARACTER -> support("readCharacter", Character.class);
            case UUID -> new Read(ClassTypeDef.of(UUID.class), (rs, c, ctx, i) -> SUPPORT_TYPE.invokeStatic("readUuid", ClassTypeDef.of(UUID.class), rs, c, conversionService(ctx)));
            case TIMESTAMP -> getter(GET_TIMESTAMP, TIMESTAMP);
            case TIME -> getter("getTime", TIME);
            case DATE -> getter("getDate", DATE);
            case BIGDECIMAL -> getter("getBigDecimal", BIG_DECIMAL);
            case BYTE_ARRAY -> getter("getBytes", TypeDef.of(byte[].class));
            default -> null;
        };
    }

    /**
     * {@code (Type) context.convertToEntityValue(i, <dynamic read of the data type>)}: a property with an
     * attribute converter, read as the general mapper reads the column for its data type and converted by the
     * property's converter with its conversion context, {@code null} included. A primitive property is read in
     * its wrapper and unboxed by the body.
     */
    private static Read attributeConverted(Read persisted, ClassElement propertyType) {
        TypeDef type = TypeDef.of(propertyType);
        ClassTypeDef boxed = type instanceof TypeDef.Primitive primitive ? primitive.wrapperType() : (ClassTypeDef) type;
        return new Read(boxed, (rs, c, ctx, i) -> ctx.invoke("convertToEntityValue", TypeDef.OBJECT, ExpressionDef.constant(i), persisted.read(rs, c, ctx, i)).cast(boxed));
    }

    /**
     * {@code (Type) context.readJson(i, rs, c)}: a JSON column, read through the query's JSON column reader with
     * the property's JSON type and argument, as the general mapper reads it.
     */
    private static Read json(ClassElement propertyType) {
        ClassTypeDef type = ClassTypeDef.of(propertyType);
        return new Read(type, (rs, c, ctx, i) -> ctx.invoke("readJson", TypeDef.OBJECT, ExpressionDef.constant(i), rs, c).cast(type));
    }

    /**
     * @return How a property of the type is read for the data type, or {@code null} when there is no typed read
     */
    @Nullable
    private static Read readFor(ClassElement type, DataType dataType) {
        if (type.isEnum()) {
            if (dataType != DataType.STRING) {
                return null;
            }
            return converted("getString", TypeDef.STRING, ClassTypeDef.of(type));
        }
        String name = type.isArray() ? type.getName() + "[]" : type.getName();
        return switch (dataType) {
            case STRING -> "java.lang.String".equals(name) ? getter("getString", TypeDef.STRING) : null;
            case LONG -> switch (name) {
                case "long" -> getter("getLong", TypeDef.Primitive.LONG);
                case "java.lang.Long" -> support("readLong", Long.class);
                default -> null;
            };
            case INTEGER -> switch (name) {
                case "int" -> getter("getInt", TypeDef.Primitive.INT);
                case "java.lang.Integer" -> support("readInteger", Integer.class);
                default -> null;
            };
            case SHORT -> switch (name) {
                case "short" -> getter("getShort", TypeDef.Primitive.SHORT);
                case "java.lang.Short" -> support("readShort", Short.class);
                default -> null;
            };
            case BYTE -> switch (name) {
                case "byte" -> getter("getByte", TypeDef.Primitive.BYTE);
                case "java.lang.Byte" -> support("readByte", Byte.class);
                default -> null;
            };
            case DOUBLE -> switch (name) {
                case "double" -> getter("getDouble", TypeDef.Primitive.DOUBLE);
                case "java.lang.Double" -> support("readDouble", Double.class);
                default -> null;
            };
            case FLOAT -> switch (name) {
                case "float" -> getter("getFloat", TypeDef.Primitive.FLOAT);
                case "java.lang.Float" -> support("readFloat", Float.class);
                default -> null;
            };
            case BOOLEAN -> switch (name) {
                case "boolean" -> getter("getBoolean", TypeDef.Primitive.BOOLEAN);
                case "java.lang.Boolean" -> support("readBoolean", Boolean.class);
                default -> null;
            };
            case CHARACTER -> switch (name) {
                // A primitive char is unboxed by the body
                case "char", "java.lang.Character" -> support("readCharacter", Character.class);
                default -> null;
            };
            case BIGDECIMAL -> switch (name) {
                case "java.math.BigDecimal" -> getter("getBigDecimal", BIG_DECIMAL);
                case "java.math.BigInteger" -> converted("getBigDecimal", BIG_DECIMAL, ClassTypeDef.of(BigInteger.class));
                default -> null;
            };
            case BYTE_ARRAY -> "byte[]".equals(name) ? getter("getBytes", TypeDef.of(byte[].class)) : null;
            case TIMESTAMP -> switch (name) {
                case "java.sql.Timestamp" -> getter(GET_TIMESTAMP, TIMESTAMP);
                case "java.time.LocalDateTime" -> converted(GET_TIMESTAMP, TIMESTAMP, ClassTypeDef.of(LocalDateTime.class));
                case "java.time.Instant" -> converted(GET_TIMESTAMP, TIMESTAMP, ClassTypeDef.of(Instant.class));
                case "java.time.OffsetDateTime" -> converted(GET_TIMESTAMP, TIMESTAMP, ClassTypeDef.of(OffsetDateTime.class));
                case "java.time.ZonedDateTime" -> converted(GET_TIMESTAMP, TIMESTAMP, ClassTypeDef.of(ZonedDateTime.class));
                case "java.time.LocalTime" -> converted(GET_TIMESTAMP, TIMESTAMP, ClassTypeDef.of(LocalTime.class));
                default -> null;
            };
            case DATE -> switch (name) {
                case "java.util.Date", "java.sql.Date" -> getter("getDate", DATE);
                case "java.time.LocalDate" -> converted("getDate", DATE, ClassTypeDef.of(LocalDate.class));
                default -> null;
            };
            case TIME -> switch (name) {
                case "java.sql.Time" -> getter("getTime", TIME);
                case "java.time.LocalTime" -> converted("getTime", TIME, ClassTypeDef.of(LocalTime.class));
                default -> null;
            };
            case UUID -> "java.util.UUID".equals(name)
                ? new Read(ClassTypeDef.of(UUID.class), (rs, c, ctx, i) -> SUPPORT_TYPE.invokeStatic("readUuid", ClassTypeDef.of(UUID.class), rs, c, conversionService(ctx)))
                : null;
            default -> null;
        };
    }

    /**
     * The creator the bean introspection instantiates the type with: for a record its declared {@code @Creator}
     * (a static factory, with or without parameters, or a constructor) else its canonical constructor; for any
     * other type the primary constructor, which is a static {@code @Creator} factory when there is one;
     * {@code null} for a no-argument constructor, which is {@code new}.
     */
    @Nullable
    private static MethodElement constructorOf(SourcePersistentEntity entity) {
        ClassElement type = entity.getClassElement();
        if (type.hasAnnotation(InstantiateWithDefaultConstructor.class)) {
            // The default creator, which is a static factory before a no-argument constructor
            MethodElement creator = type.getDefaultConstructor().orElse(null);
            return creator != null && creator.isStatic() ? creator : null;
        }
        if (type.isRecord()) {
            return recordCreator(entity);
        }
        // The introspection's creator: a static @Creator factory, whatever its arity, or a @Creator constructor
        // before anything else
        MethodElement primary = type.getPrimaryConstructor().orElse(null);
        if (primary != null && primary.isStatic()) {
            return primary;
        }
        return primary != null && primary.getParameters().length > 0 ? primary : null;
    }

    /**
     * A record's creator: its declared creator by stereotype as the introspection finds it ({@code @Creator},
     * Jackson's {@code @JsonCreator}, ...), else the canonical constructor, the one whose parameters are the components
     * in order and type whatever other constructors exist (an extra no-argument constructor can be the primary one, a
     * constructor naming the same parameters in another order is not the canonical one). Enumerating the methods
     * postpones the element when one of them names a type generated later in this compilation; the entity then
     * keeps the runtime mappers (see visitClass).
     */
    @Nullable
    private static MethodElement recordCreator(SourcePersistentEntity entity) {
        ClassElement type = entity.getClassElement();
        MethodElement creator = type.getEnclosedElement(ElementQuery.ALL_METHODS.onlyDeclared().onlyStatic().annotated(am -> am.hasStereotype(Creator.class))).orElse(null);
        if (creator != null) {
            return creator;
        }
        creator = type.getEnclosedElement(ElementQuery.CONSTRUCTORS.annotated(am -> am.hasStereotype(Creator.class))).orElse(null);
        if (creator != null) {
            return creator.getParameters().length > 0 ? creator : null;
        }
        // The components, in declaration order, are the record's instance fields; the canonical constructor takes
        // them in that order and in their types, which another constructor naming the same parameters does not
        List<String> components = new ArrayList<>();
        for (FieldElement field : type.getEnclosedElements(ElementQuery.ALL_FIELDS.onlyDeclared().onlyInstance())) {
            components.add(field.getName() + ":" + field.getType().getName());
        }
        for (MethodElement candidate : type.getEnclosedElements(ElementQuery.CONSTRUCTORS.filter(c -> !c.isPrivate()))) {
            List<String> parameters = new ArrayList<>();
            for (ParameterElement parameter : candidate.getParameters()) {
                parameters.add(parameter.getName() + ":" + parameter.getType().getName());
            }
            if (!parameters.isEmpty() && parameters.equals(components)) {
                return candidate;
            }
        }
        return null;
    }

    private static SourcePersistentProperty property(Member member) {
        return member instanceof Leaf leaf ? leaf.property() : ((Node) member).requireAssociation();
    }

    private static Element element(Association association) {
        return ((SourcePersistentProperty) association).getPropertyElement();
    }

    /**
     * @return Whether the class was written in Kotlin: KAPT runs the Java processors against Java stubs, which
     * keep the {@code kotlin.Metadata} annotation of the class
     */
    private static boolean isKotlin(ClassElement element) {
        if (element.hasDeclaredAnnotation(KOTLIN_METADATA)) {
            return true;
        }
        if (element.getNativeType() instanceof JavaNativeElement nativeElement && nativeElement.element() != null) {
            for (AnnotationMirror mirror : nativeElement.element().getAnnotationMirrors()) {
                if (KOTLIN_METADATA.equals(mirror.getAnnotationType().asElement().toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return Whether a type can be named by the generated class: it and every type enclosing it accessible from
     * the generated class's package
     */
    private static boolean isTypeAccessible(ClassElement type, String packageName) {
        ClassElement current = type.isArray() ? type.fromArray() : type;
        if (current.isPrimitive()) {
            return true;
        }
        while (current != null) {
            if (!isAccessible(current, packageName)) {
                return false;
            }
            current = current.getEnclosingType().orElse(null);
        }
        for (ClassElement argument : type.getTypeArguments().values()) {
            // The generated cast and local name the type arguments as well
            if (!isTypeAccessible(argument, packageName)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIdentityOrVersion(SourcePersistentEntity entity, SourcePersistentProperty property) {
        return (entity.hasIdentity() && entity.getIdentity().equals(property))
            || (entity.hasVersion() && entity.getVersion().equals(property));
    }

    /**
     * @return Whether the type declares {@code withName(value)} (with the introspection's configured prefix), which
     * {@code BeanProperty.withValue} calls for a read-only property
     */
    private static boolean hasWither(ClassElement type, SourcePersistentProperty property) {
        String prefix = type.stringValue(Introspected.class, "withPrefix").orElse("with");
        String name = prefix + NameUtils.capitalize(property.getName());
        return type.getEnclosedElement(ElementQuery.ALL_METHODS.named(name).filter(m -> m.getParameters().length == 1 && !m.isStatic())).isPresent();
    }

    /**
     * @return The names of the entity's identity and version, in the order the general mapper sets them
     */
    private static List<String> keyed(SourcePersistentEntity entity) {
        List<String> names = new ArrayList<>(2);
        if (entity.hasIdentity()) {
            names.add(entity.getIdentity().getName());
        }
        if (entity.hasVersion()) {
            names.add(entity.getVersion().getName());
        }
        return names;
    }

    /**
     * The setter a property that is not a constructor argument is written through. A property without one, or
     * with a private one, is read-only and skipped as the general mapper skips it. One the introspection writes
     * through its field (see {@code @Introspected(accessKind = FIELD)}) makes the entity unsupported, as the Java
     * source generator renders no field access on another object; so does a setter the generated class cannot
     * call.
     *
     * @param property    The property
     * @param packageName The package of the generated class
     * @return The setter, or {@code null} for a read-only property
     */
    @Nullable
    private static MethodElement writeMethod(SourcePersistentProperty property, String packageName) {
        PropertyElement element = property.getPropertyElement();
        MemberElement member = element.getWriteMember().orElse(null);
        if (member == null || member.isPrivate() || (member instanceof FieldElement field && field.isFinal())) {
            return null;
        }
        String what = "the property " + property.getName() + " of " + member.getDeclaringType().getName();
        if (!(member instanceof MethodElement setter)) {
            throw new UnsupportedEntityException(what + " is written through its field", element);
        }
        if (!isAccessible(setter, packageName)) {
            throw new UnsupportedEntityException("the setter of " + what + " is not accessible from the package " + packageName, element);
        }
        checkThrows(setter, "the setter of " + what);
        return setter;
    }

    /**
     * @return Whether a class or a member is accessible from the generated class: public, or neither private nor
     * in another package
     */
    private static boolean isAccessible(Element element, String packageName) {
        if (element.isPublic()) {
            return true;
        }
        if (element.isPrivate()) {
            return false;
        }
        String declaringPackage = element instanceof MemberElement member ? member.getDeclaringType().getPackageName() : ((ClassElement) element).getPackageName();
        return packageName.equals(declaringPackage);
    }

    /**
     * {@code map} throws {@link SQLException} alone, so a creator or a setter declaring another checked exception
     * makes the entity unsupported.
     */
    private static void checkThrows(MethodElement method, String what) {
        for (ClassElement thrown : method.getThrownTypes()) {
            if (!thrown.isAssignable(RuntimeException.class) && !thrown.isAssignable(Error.class) && !thrown.isAssignable(SQLException.class)) {
                throw new UnsupportedEntityException(what + " declares the checked exception " + thrown.getName(), method);
            }
        }
    }

    private static String path(List<Association> associations, PersistentProperty property) {
        StringBuilder sb = new StringBuilder();
        for (Association association : associations) {
            sb.append(association.getName()).append('.');
        }
        return sb.append(property.getName()).toString();
    }

    /**
     * The typed read of one column.
     *
     * @param type       The type of the value
     * @param expression Builds the read from the result set, the column, the context and the column index
     */
    private record Read(TypeDef type, Expression expression) {

        ExpressionDef read(VariableDef rs, ExpressionDef column, VariableDef context, int index) {
            return expression.apply(rs, column, context, index);
        }

        /**
         * Builds the read of a column.
         */
        @FunctionalInterface
        interface Expression {
            /**
             * @param rs      The result set
             * @param column  The ordinal
             * @param context The generated row mapper context
             * @param index   The index of the column in the mapper's columns
             * @return The value
             */
            ExpressionDef apply(VariableDef rs, ExpressionDef column, VariableDef context, int index);
        }
    }

    /**
     * Thrown while the model is built for an entity the mapper cannot be generated for: flow control to the one
     * place that reports the reason, so it carries no stack trace.
     */
    private static final class UnsupportedEntityException extends RuntimeException {
        private final transient Element element;

        UnsupportedEntityException(String message, Element element) {
            super(message, null, false, false);
            this.element = element;
        }

        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }

    private sealed interface Member permits Leaf, Node {
    }

    /**
     * A column: one persistent property reached through zero or more associations.
     *
     * @param index    The position in the column name array
     * @param property The property
     * @param path     The property path from the entity
     * @param column   The column name
     * @param read     The typed read
     */
    private record Leaf(int index, SourcePersistentProperty property, String path, String column, Read read) implements Member {

        boolean isPrimitive() {
            return property.getType().isPrimitive() && !property.getType().isArray();
        }
    }

    /**
     * An object to build: the entity, an embedded value or the target of a single ended association holding its
     * identity.
     */
    private static final class Node implements Member {
        final SourcePersistentEntity entity;
        @Nullable
        final SourceAssociation association;
        final Map<String, Member> members = new LinkedHashMap<>();
        @Nullable
        MethodElement constructor;

        Node(SourcePersistentEntity entity, @Nullable SourceAssociation association) {
            this.entity = entity;
            this.association = association;
        }

        ClassElement type() {
            return entity.getClassElement();
        }

        SourceAssociation requireAssociation() {
            return Objects.requireNonNull(association);
        }

        Member member(String name) {
            return Objects.requireNonNull(members.get(name));
        }

        Node child(Association association) {
            Member member = members.get(association.getName());
            if (member instanceof Node node) {
                return node;
            }
            SourceAssociation source = (SourceAssociation) association;
            Node node = new Node(source.getAssociatedEntity(), source);
            members.put(association.getName(), node);
            return node;
        }

        boolean isEmbedded() {
            return association instanceof Embedded;
        }

        /**
         * @return Whether the object stands for an association target that is null when its identity is
         */
        boolean isAssociationTarget() {
            return association != null && !isEmbedded();
        }

        boolean isRoot() {
            return association == null;
        }
    }

    /**
     * The columns of an entity and the tree of objects they build, resolved once per entity.
     */
    private static final class Model {
        final Node root;
        final List<Leaf> leaves = new ArrayList<>();
        /**
         * The package of the generated class, which is the entity's.
         */
        final String packageName;

        private Model(Node root) {
            this.root = root;
            this.packageName = root.type().getPackageName();
        }

        /**
         * @return The model, or {@code null} after warning when no mapper can be generated for the entity
         */
        @Nullable
        static Model of(SourcePersistentEntity entity, VisitorContext context, boolean report) {
            try {
                Model model = new Model(new Node(entity, null));
                model.collect(entity, context);
                model.resolveConstructors(model.root);
                model.index(model.root);
                return model;
            } catch (UnsupportedEntityException e) {
                if (report) {
                    context.info(NO_MAPPER + entity.getName() + ": " + e.getMessage() + ". Rows are mapped at runtime.", e.element);
                }
                return null;
            }
        }

        private void collect(SourcePersistentEntity entity, VisitorContext context) {
            if (entity.hasCompositeIdentity()) {
                throw new UnsupportedEntityException("the entity has a composite identity", entity.getClassElement());
            }
            PersistentEntityUtils.traversePersistentProperties(entity, true, true, (associations, property) -> {
                Node node = root;
                Node owner = null;
                // The general mapper names an embedded value's columns by the embeddable's own strategy when it has one
                NamingStrategy strategy = entity.getNamingStrategy();
                for (Association association : associations) {
                    if (association instanceof Embedded) {
                        strategy = ((SourcePersistentEntity) association.getAssociatedEntity()).findNamingStrategy().orElse(strategy);
                    } else {
                        if (association.getAnnotationMetadata().hasAnnotation(JoinColumns.class)) {
                            throw new UnsupportedEntityException("the association " + association.getName() + " declares join columns", element(association));
                        }
                        if (owner != null && node.isEmbedded() && association.getAssociatedEntity().getName().equals(owner.entity.getName())) {
                            // The general mapper wires the owner being read into the embedded value, not an identity-only instance
                            throw new UnsupportedEntityException("the embedded value " + node.requireAssociation().getName() + " refers back to its owner through " + association.getName(), element(association));
                        }
                    }
                    owner = node;
                    node = node.child(association);
                }
                SourcePersistentProperty source = (SourcePersistentProperty) property;
                String path = path(associations, property);
                if (!isTypeAccessible(source.getType(), packageName)) {
                    // The generated class names the type in a cast and a local
                    throw new UnsupportedEntityException("the type " + source.getType().getName() + " of the property " + path + " is not accessible from the package " + packageName, source.getPropertyElement());
                }
                Read read = readOf(source, path, context);
                String alias = source.getAlias();
                if (alias != null && !alias.isEmpty() && !associations.isEmpty()) {
                    throw new UnsupportedEntityException("the property " + path + " has an alias", source.getPropertyElement());
                }
                String column = alias != null && !alias.isEmpty() ? alias : strategy.mappedName(associations, property);
                node.members.put(property.getName(), new Leaf(-1, source, path, column, read));
            });
        }

        /**
         * How a property is read: by the typed getter of its data type, through the conversion service when the
         * getter does not return the property type, through its attribute converter when it has one, and through
         * the query's JSON column reader for a JSON column. The
         * converter and the data type are read from the element, where {@link MappedEntityVisitor} recorded the ones
         * it resolved (from {@code @TypeDef} or the configured data converters); the source property cached the
         * members before that.
         */
        private static Read readOf(SourcePersistentProperty source, String path, VisitorContext context) {
            PropertyElement element = source.getPropertyElement();
            DataType dataType = element.enumValue(MappedProperty.class, "type", DataType.class).orElseGet(source::getDataType);
            String converter = element.stringValue(MappedProperty.class, "converter").filter(c -> !Object.class.getName().equals(c)).orElse(null);
            if (dataType == DataType.JSON) {
                if (converter != null) {
                    throw new UnsupportedEntityException("the JSON property " + path + " has an attribute converter", element);
                }
                return json(source.getType());
            }
            if (converter == null) {
                Read read = readFor(source.getType(), dataType);
                if (read == null) {
                    throw new UnsupportedEntityException("the property " + path + " of type " + source.getType().getName() + " has no typed read for data type " + dataType, element);
                }
                return read;
            }
            if (context.getClassElement(converter).filter(c -> c.isAssignable(RESULT_READER_CONVERTER)).isPresent()) {
                throw new UnsupportedEntityException("the attribute converter of the property " + path + " reads the result set itself", element);
            }
            Read persisted = persistedRead(dataType);
            if (persisted == null) {
                throw new UnsupportedEntityException("the attribute converter of the property " + path + " persists data type " + dataType + ", which the general mapper reads through a conversion", element);
            }
            return attributeConverted(persisted, source.getType());
        }

        /**
         * Numbers the leaves that survived in traversal order, which is the order of the column name array.
         */
        private void index(Node node) {
            for (Map.Entry<String, Member> entry : node.members.entrySet()) {
                if (entry.getValue() instanceof Leaf leaf) {
                    Leaf indexed = new Leaf(leaves.size(), leaf.property(), leaf.path(), leaf.column(), leaf.read());
                    leaves.add(indexed);
                    entry.setValue(indexed);
                } else {
                    index((Node) entry.getValue());
                }
            }
        }

        /**
         * Picks the constructor of every object the way the bean introspection does and checks that every
         * argument is a column or an object of the model; a member that is neither an argument nor has a setter is
         * dropped, unless it is the identity or the version.
         */
        private void resolveConstructors(Node node) {
            if (node.isAssociationTarget() && node.entity.hasCompositeIdentity()) {
                // The general mapper builds no target from a composite identity
                throw new UnsupportedEntityException("the target of the association " + node.requireAssociation().getName() + " has a composite identity", element(node.requireAssociation()));
            }
            MethodElement constructor = constructorOf(node.entity);
            checkAccessible(node, constructor);
            node.constructor = constructor;
            Set<String> arguments = constructor == null ? Set.of() : arguments(node, constructor);
            node.members.keySet().removeAll(unsettable(node, arguments));
            for (Member member : node.members.values()) {
                if (member instanceof Node child) {
                    resolveConstructors(child);
                }
            }
        }

        /**
         * The generated class instantiates every object of the model, so each type and the creator it is built
         * with (the no-argument constructor when there is no other) must be accessible from its package, and the
         * creator must not declare a checked exception.
         */
        private void checkAccessible(Node node, @Nullable MethodElement constructor) {
            ClassElement type = node.type();
            if (!isAccessible(type, packageName)) {
                throw new UnsupportedEntityException("the type " + type.getName() + " is not accessible from the package " + packageName, type);
            }
            if (!type.getTypeArguments().isEmpty()) {
                // The persistent entity of a generic embeddable is shared by its owners, bound to the first one's arguments
                throw new UnsupportedEntityException("the type " + type.getName() + " is generic", type);
            }
            MethodElement creator = constructor != null ? constructor : type.getDefaultConstructor().filter(c -> !c.isStatic()).orElse(null);
            if ((creator == null || !creator.isStatic()) && (type.isAbstract() || type.isInterface())) {
                throw new UnsupportedEntityException("the type " + type.getName() + " is abstract", type);
            }
            if (creator == null) {
                // The generated class would emit new T() without a constructor to call
                throw new UnsupportedEntityException("the type " + type.getName() + " has no accessible no-argument constructor", type);
            }
            if (!isAccessible(creator, packageName)) {
                throw new UnsupportedEntityException("the creator of " + type.getName() + " is not accessible from the package " + packageName, creator);
            }
            checkThrows(creator, "the creator of " + type.getName());
        }

        /**
         * @return The names of the creator's arguments, each of which is a member of the object
         */
        private static Set<String> arguments(Node node, MethodElement constructor) {
            if (node.isAssociationTarget() && !(constructor.getParameters().length == 1 && node.members.size() == 1)) {
                // The general mapper builds the target of an unjoined association from its identity alone
                throw new UnsupportedEntityException("the target of the association " + node.requireAssociation().getName() + " cannot be built from its identity alone", element(node.requireAssociation()));
            }
            Set<String> arguments = new HashSet<>();
            for (ParameterElement parameter : constructor.getParameters()) {
                if (!node.members.containsKey(parameter.getName())) {
                    throw new UnsupportedEntityException("the constructor argument " + parameter.getName() + " of " + node.type().getName() + " is not a column", parameter);
                }
                arguments.add(parameter.getName());
            }
            return arguments;
        }

        /**
         * @return The members that are neither creator arguments nor have a setter, which neither mapper sets;
         * the identity or the version among them makes the entity unsupported
         */
        private List<String> unsettable(Node node, Set<String> arguments) {
            List<String> dropped = new ArrayList<>();
            for (Map.Entry<String, Member> entry : node.members.entrySet()) {
                SourcePersistentProperty property = property(entry.getValue());
                if (arguments.contains(entry.getKey())) {
                    if (node.isRoot() && isIdentityOrVersion(node.entity, property) && writeMethod(property, packageName) == null && hasWither(node.type(), property)) {
                        // The general mapper applies the stored value through the wither, which the generated class does not
                        throw new UnsupportedEntityException("the property " + property.getName() + " of " + node.type().getName() + " has a wither", property.getPropertyElement());
                    }
                    continue;
                }
                if (writeMethod(property, packageName) == null) {
                    if (isIdentityOrVersion(node.entity, property)) {
                        throw new UnsupportedEntityException("the property " + property.getName() + " of " + node.type().getName() + " cannot be set", property.getPropertyElement());
                    }
                    dropped.add(entry.getKey());
                }
            }
            return dropped;
        }
    }

    /**
     * Emits the body of {@code map}: the columns of each object read into locals, then the object built, innermost
     * first.
     */
    private static final class Body {
        private final VariableDef rs;
        private final VariableDef columns;
        private final VariableDef context;
        private final List<StatementDef> statements = new ArrayList<>();
        /**
         * The local holding the value of each column, in the property type (the wrapper for a primitive char).
         */
        private final Map<Leaf, VariableDef> values = new HashMap<>();
        /**
         * Whether the column of each leaf was NULL, and whether it was not.
         */
        private final Map<Leaf, ExpressionDef.ConditionExpressionDef> nulls = new HashMap<>();
        private final Map<Leaf, ExpressionDef.ConditionExpressionDef> presents = new HashMap<>();
        private final String packageName;
        private int locals;

        Body(VariableDef rs, VariableDef columns, VariableDef context, String packageName) {
            this.rs = rs;
            this.columns = columns;
            this.context = context;
            this.packageName = packageName;
        }

        StatementDef build(Node root) {
            VariableDef entity = construct(root);
            statements.add(entity.returning());
            return StatementDef.multi(statements);
        }

        private void read(Leaf leaf) {
            // int cN = GeneratedRowMapperSupport.column(columns, N): the Java source generator of Sourcegen 2.1,
            // which the core BOM pins, renders no array element expression
            StatementDef.DefineAndAssign column = SUPPORT_TYPE.invokeStatic("column", TypeDef.Primitive.INT, columns, ExpressionDef.constant(leaf.index()))
                .newLocal("c" + leaf.index());
            statements.add(column);
            StatementDef.DefineAndAssign value = leaf.read().read(rs, column.variable(), context, leaf.index()).newLocal("v" + leaf.index());
            statements.add(value);
            VariableDef local = value.variable();
            values.put(leaf, local);
            if (leaf.read().type().isPrimitive()) {
                // the local nN records whether vN, which the getters return as zero for NULL, was in fact NULL
                ExpressionDef.ConditionExpressionDef zero = leaf.read().type().equals(TypeDef.Primitive.BOOLEAN)
                    ? local.isFalse()
                    : local.compare(ExpressionDef.ComparisonOperation.OpType.EQUAL_TO, ((TypeDef.Primitive) leaf.read().type()).constant(0));
                StatementDef.DefineAndAssign isNull = zero.and(rs.invoke("wasNull", TypeDef.Primitive.BOOLEAN).isTrue()).newLocal("n" + leaf.index());
                statements.add(isNull);
                nulls.put(leaf, isNull.variable().isTrue());
                presents.put(leaf, isNull.variable().isFalse());
            } else {
                nulls.put(leaf, local.isNull());
                presents.put(leaf, local.isNonNull());
            }
        }

        /**
         * @return The value of a leaf in the property type: the local, unboxed for a primitive property read in
         * its wrapper (a char, or a converted primitive)
         */
        private ExpressionDef value(Leaf leaf) {
            VariableDef local = Objects.requireNonNull(values.get(leaf));
            if (leaf.isPrimitive() && !leaf.read().type().isPrimitive()) {
                TypeDef.Primitive primitive = (TypeDef.Primitive) TypeDef.of(leaf.property().getType());
                return local.invoke(primitive.name() + "Value", primitive);
            }
            return local;
        }

        /**
         * Reads the columns of an object, builds its nested objects and the object itself, and returns the local
         * holding it.
         */
        private VariableDef construct(Node node) {
            return construct(node, false);
        }

        /**
         * @param constructorBound Whether the object is a constructor argument of its parent
         */
        private VariableDef construct(Node node, boolean constructorBound) {
            Members members = readMembers(node);
            ClassTypeDef type = ClassTypeDef.of(node.type());
            MethodElement constructor = node.constructor;
            Set<String> consumed = new HashSet<>();
            List<ExpressionDef> arguments = new ArrayList<>();
            if (constructor != null) {
                for (ParameterElement parameter : constructor.getParameters()) {
                    arguments.add(bound(Objects.requireNonNull(members.built.get(parameter.getName())), node.member(parameter.getName()), parameter));
                    consumed.add(parameter.getName());
                }
            }
            ExpressionDef instance = instantiation(type, constructor, arguments);
            if (node.isRoot()) {
                // A required argument that is NULL fails as in the general mapper
                List<String> required = requiredArguments(node, constructor);
                for (String argument : required) {
                    statements.add(condition(members.isNull, argument).doIf(DATA_ACCESS_EXCEPTION.instantiate(
                        ExpressionDef.constant("Null value read for non-null constructor argument [" + argument + "] of type: " + node.type().getName())
                    ).doThrow()));
                }
                // Then the introspection rejects a NULL for a parameter not declared nullable, whatever the property says
                for (String argument : nonNullableParameters(constructor)) {
                    if (!required.contains(argument)) {
                        statements.add(condition(members.isNull, argument).doIf(DATA_ACCESS_EXCEPTION.instantiate(
                            ExpressionDef.constant("Error instantiating entity [" + node.type().getName() + "]: Null argument specified for [" + argument + "]. If this argument is allowed to be null annotate it with @Nullable")
                        ).doThrow()));
                    }
                }
                StatementDef.DefineAndAssign object = instance.newLocal("o" + locals++);
                statements.add(object);
                statements.addAll(setters(node, object.variable(), members.built, members.present, consumed));
                return object.variable();
            }
            // An embedded value or an association target exists under a condition
            StatementDef.DefineAndAssign object = ExpressionDef.nullValue().cast(type).newLocal("o" + locals++);
            statements.add(object);
            VariableDef local = object.variable();
            // The general mapper hands a constructor a target built with its no-argument constructor even when the
            // foreign key is NULL (an identity-only instance whose identity is null); a setter it leaves uncalled
            ExpressionDef.ConditionExpressionDef exists = node.isAssociationTarget() && constructor == null && constructorBound
                ? null
                : exists(node, constructor, members.present);
            List<StatementDef> creation = new ArrayList<>();
            if (node.isEmbedded()) {
                // The general mapper hands the arguments to the introspection, which rejects a NULL for one not
                // declared nullable (for an optional value, once another argument is present)
                for (String argument : nonNullableParameters(constructor)) {
                    creation.add(condition(members.isNull, argument).doIf(DATA_ACCESS_EXCEPTION.instantiate(
                        ExpressionDef.constant("Error instantiating entity [" + node.type().getName() + "]: Null argument specified for [" + argument + "]. If this argument is allowed to be null annotate it with @Nullable")
                    ).doThrow()));
                }
            }
            creation.add(local.assign(instance));
            creation.addAll(setters(node, local, members.built, members.present, consumed));
            statements.add(exists == null ? StatementDef.multi(creation) : exists.doIf(StatementDef.multi(creation)));
            return local;
        }

        private static boolean isConstructorArgument(Node node, String name) {
            if (node.constructor == null) {
                return false;
            }
            for (ParameterElement parameter : node.constructor.getParameters()) {
                if (parameter.getName().equals(name)) {
                    return true;
                }
            }
            return false;
        }

        private Members readMembers(Node node) {
            Members members = new Members(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
            for (Map.Entry<String, Member> entry : node.members.entrySet()) {
                if (entry.getValue() instanceof Leaf leaf) {
                    read(leaf);
                    members.built.put(entry.getKey(), value(leaf));
                    members.isNull.put(entry.getKey(), nulls.get(leaf));
                    members.present.put(entry.getKey(), presents.get(leaf));
                } else {
                    VariableDef child = construct((Node) entry.getValue(), isConstructorArgument(node, entry.getKey()));
                    members.built.put(entry.getKey(), child);
                    members.isNull.put(entry.getKey(), child.isNull());
                    members.present.put(entry.getKey(), child.isNonNull());
                }
            }
            return members;
        }

        /**
         * The argument cast to the parameter's declared type when the local's type differs (a {@code java.sql.Timestamp}
         * read for a {@code java.util.Date} parameter), so the call binds to the selected creator and not to an
         * overload the local's type would select, which may declare a checked exception.
         */
        private static ExpressionDef bound(ExpressionDef value, Member member, ParameterElement parameter) {
            if (!(member instanceof Leaf leaf)) {
                return value;
            }
            TypeDef parameterType = TypeDef.of(parameter.getType());
            TypeDef valueType = leaf.isPrimitive() && !leaf.read().type().isPrimitive() ? TypeDef.of(leaf.property().getType()) : leaf.read().type();
            return sameType(valueType, parameterType) ? value : value.cast(parameterType);
        }

        private static boolean sameType(TypeDef a, TypeDef b) {
            if (a instanceof ClassTypeDef ca && b instanceof ClassTypeDef cb) {
                return ca.getName().equals(cb.getName());
            }
            return a.equals(b);
        }

        /**
         * {@code new T(args)}, {@code T.create(args)} for a static creator, or {@code new T()}.
         */
        private static ExpressionDef instantiation(ClassTypeDef type, @Nullable MethodElement constructor, List<ExpressionDef> arguments) {
            if (constructor == null) {
                return type.instantiate();
            }
            if (constructor.isStatic()) {
                return type.invokeStatic(constructor, arguments);
            }
            return type.instantiate(constructor, arguments);
        }

        /**
         * @return The names of the creator's parameters not declared nullable, which the introspection rejects a
         * null for (the property's own nullability is what the general mapper checks before instantiation)
         */
        private static List<String> nonNullableParameters(@Nullable MethodElement constructor) {
            List<String> names = new ArrayList<>();
            if (constructor != null) {
                for (ParameterElement parameter : constructor.getParameters()) {
                    if (!parameter.isNullable()) {
                        names.add(parameter.getName());
                    }
                }
            }
            return names;
        }

        /**
         * @return The names of the creator's arguments whose property may not be null
         */
        private static List<String> requiredArguments(Node node, @Nullable MethodElement constructor) {
            List<String> required = new ArrayList<>();
            if (constructor != null) {
                for (ParameterElement parameter : constructor.getParameters()) {
                    if (!property(node.member(parameter.getName())).isOptional()) {
                        required.add(parameter.getName());
                    }
                }
            }
            return required;
        }

        /**
         * The condition under which an embedded value or an association target exists: the target when its identity
         * is not null; a nullable embedded value when any of its constructor arguments is not null, or, built with a
         * no-argument constructor, when any of its members is (the general mapper's all-null arguments and no-value
         * rules); a required embedded value when none of its required constructor arguments is null ({@code null}
         * for always).
         */
        private static ExpressionDef.@Nullable ConditionExpressionDef exists(Node node,
                                                                   @Nullable MethodElement constructor,
                                                                   Map<String, ExpressionDef.ConditionExpressionDef> present) {
            if (node.isAssociationTarget()) {
                return present.values().iterator().next();
            }
            ExpressionDef.ConditionExpressionDef exists = null;
            if (node.requireAssociation().isOptional()) {
                List<String> names = new ArrayList<>();
                if (constructor != null && constructor.getParameters().length > 0) {
                    for (ParameterElement parameter : constructor.getParameters()) {
                        names.add(parameter.getName());
                    }
                } else {
                    names.addAll(present.keySet());
                }
                for (String name : names) {
                    ExpressionDef.ConditionExpressionDef p = condition(present, name);
                    exists = exists == null ? p : exists.or(p);
                }
                return exists;
            }
            for (String argument : requiredArguments(node, constructor)) {
                ExpressionDef.ConditionExpressionDef p = condition(present, argument);
                exists = exists == null ? p : exists.and(p);
            }
            return exists;
        }

        private static ExpressionDef.ConditionExpressionDef condition(Map<String, ExpressionDef.ConditionExpressionDef> conditions, String name) {
            return Objects.requireNonNull(conditions.get(name));
        }

        /**
         * The statements setting the members after construction, in the general mapper's order: the entity's
         * identity, then its version, through their setters when they have one even as constructor arguments (a
         * constructor that does not keep them still yields the stored values), then the members that are not
         * constructor arguments. A column is set when it is not NULL, an association target when its identity is
         * not NULL (the general mapper leaves the setter uncalled, as the association is unjoined), an embedded
         * value always, null included.
         */
        private List<StatementDef> setters(Node node,
                                           VariableDef local,
                                           Map<String, ExpressionDef> built,
                                           Map<String, ExpressionDef.ConditionExpressionDef> present,
                                           Set<String> consumed) {
            List<StatementDef> setters = new ArrayList<>();
            List<String> keyed = node.isRoot() ? keyed(node.entity) : List.of();
            for (String name : keyed) {
                Member member = node.members.get(name);
                if (member != null && (!consumed.contains(name) || writeMethod(property(member), packageName) != null)) {
                    setters.add(setter(local, name, member, built, present));
                }
            }
            for (Map.Entry<String, Member> entry : node.members.entrySet()) {
                if (consumed.contains(entry.getKey()) || keyed.contains(entry.getKey())) {
                    continue;
                }
                setters.add(setter(local, entry.getKey(), entry.getValue(), built, present));
            }
            return setters;
        }

        private StatementDef setter(VariableDef local,
                                    String name,
                                    Member member,
                                    Map<String, ExpressionDef> built,
                                    Map<String, ExpressionDef.ConditionExpressionDef> present) {
            SourcePersistentProperty property = property(member);
            ExpressionDef value = Objects.requireNonNull(built.get(name));
            StatementDef set = local.invoke(Objects.requireNonNull(writeMethod(property, packageName)), value);
            if (member instanceof Leaf || ((Node) member).isAssociationTarget()) {
                return condition(present, name).doIf(set);
            }
            return set;
        }

        /**
         * The values of an object's members: a column read into a local, a nested object built, with whether each
         * is null and whether it is present.
         *
         * @param built   The value of each member, by name
         * @param isNull  Whether each member is null
         * @param present Whether each member is not null
         */
        private record Members(Map<String, ExpressionDef> built,
                               Map<String, ExpressionDef.ConditionExpressionDef> isNull,
                               Map<String, ExpressionDef.ConditionExpressionDef> present) {
        }
    }
}
