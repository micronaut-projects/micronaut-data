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
package io.micronaut.data.processor.visitors.finders;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.async.annotation.SingleResult;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.data.annotation.DataAnnotationUtils;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.Slice;
import io.micronaut.data.processor.visitors.MatchContext;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.MethodElement;
import io.micronaut.inject.ast.ParameterElement;
import org.reactivestreams.Publisher;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URL;
import java.nio.charset.Charset;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.chrono.ChronoLocalDate;
import java.time.temporal.Temporal;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import java.util.stream.Stream;

/**
 * Internal utility methods.
 *
 * @author graemerocher
 * @since 1.0.0
 */
@Internal
public class TypeUtils {

    /**
     * The data types of the primitive types, which are fixed.
     */
    static final Map<String, DataType> PRIMITIVE_DATA_TYPES = Map.of(
        boolean.class.getName(), DataType.BOOLEAN,
        byte.class.getName(), DataType.BYTE,
        char.class.getName(), DataType.CHARACTER,
        short.class.getName(), DataType.SHORT,
        int.class.getName(), DataType.INTEGER,
        long.class.getName(), DataType.LONG,
        float.class.getName(), DataType.FLOAT,
        double.class.getName(), DataType.DOUBLE
    );

    /**
     * The data types of the primitive array types, which are fixed.
     */
    static final Map<String, DataType> PRIMITIVE_ARRAY_DATA_TYPES = Map.of(
        boolean.class.getName(), DataType.BOOLEAN_ARRAY,
        byte.class.getName(), DataType.BYTE_ARRAY,
        char.class.getName(), DataType.CHARACTER_ARRAY,
        short.class.getName(), DataType.SHORT_ARRAY,
        int.class.getName(), DataType.INTEGER_ARRAY,
        long.class.getName(), DataType.LONG_ARRAY,
        float.class.getName(), DataType.FLOAT_ARRAY,
        double.class.getName(), DataType.DOUBLE_ARRAY
    );

    /**
     * The data types of standard JDK types that {@link #resolveDataType(ClassElement, Map)} resolves
     * before the configured data types are consulted, so the result only depends on the type name.
     */
    static final Map<String, DataType> STANDARD_DATA_TYPES = Map.ofEntries(
        Map.entry(String.class.getName(), DataType.STRING),
        Map.entry(Boolean.class.getName(), DataType.BOOLEAN),
        Map.entry(Byte.class.getName(), DataType.BYTE),
        Map.entry(Character.class.getName(), DataType.CHARACTER),
        Map.entry(Short.class.getName(), DataType.SHORT),
        Map.entry(Integer.class.getName(), DataType.INTEGER),
        Map.entry(Long.class.getName(), DataType.LONG),
        Map.entry(Float.class.getName(), DataType.FLOAT),
        Map.entry(Double.class.getName(), DataType.DOUBLE),
        Map.entry(BigDecimal.class.getName(), DataType.BIGDECIMAL),
        Map.entry(BigInteger.class.getName(), DataType.BIGDECIMAL),
        Map.entry(UUID.class.getName(), DataType.UUID),
        Map.entry(LocalDate.class.getName(), DataType.DATE),
        Map.entry(LocalDateTime.class.getName(), DataType.TIMESTAMP),
        Map.entry(LocalTime.class.getName(), DataType.TIMESTAMP),
        Map.entry(Instant.class.getName(), DataType.TIMESTAMP),
        Map.entry(OffsetDateTime.class.getName(), DataType.TIMESTAMP),
        Map.entry(ZonedDateTime.class.getName(), DataType.TIMESTAMP),
        Map.entry(URI.class.getName(), DataType.STRING),
        Map.entry(URL.class.getName(), DataType.STRING),
        Map.entry(Locale.class.getName(), DataType.STRING)
    );

    private static final Class<?>[] STRING_CONVERTIBLE_TYPES = {Charset.class, TimeZone.class, Locale.class, URL.class, URI.class};

    @Nullable
    public static ClassElement getKotlinCoroutineProducedType(MethodElement methodElement) {
        if (!methodElement.isSuspend()) {
            throw new IllegalStateException("Not a coroutine method!");
        }
        ClassElement returnType = methodElement.getGenericReturnType();
        if (returnType.getName().equals("kotlinx.coroutines.flow.Flow")) {
            return returnType.getFirstTypeArgument().orElse(null);
        }
        ParameterElement[] suspendParameters = methodElement.getSuspendParameters();
        return suspendParameters[suspendParameters.length - 1].getGenericType().getFirstTypeArgument().orElse(null);
    }

    /**
     * Is the element an iterable of an entity.
     *
     * @param type The type
     * @return True if is
     */
    public static boolean isIterableOfEntity(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        if (type.isArray() && isEntity(type.fromArray())) {
            return true;
        }
        return isIterableOfDto(type) && hasPersistedTypeArgument(type);
    }

    /**
     * Is the element an iterable of a DTO.
     *
     * @param type The type
     * @return True if is
     */
    public static boolean isIterableOfDto(@Nullable ClassElement type) {
        return type != null && type.isAssignable(Iterable.class) && isDto(type.getFirstTypeArgument().orElse(null));
    }

    /**
     * Is the given type a container type of entity.
     * @param type The type
     * @return True if it is
     */
    public static boolean isEntityContainerType(@Nullable ClassElement type) {
        return isContainerType(type)
                && hasPersistedTypeArgument(type);
    }

    /**
     * Does the given type have an {@link MappedEntity} or {@link Introspected}.
     * @param type The type
     * @return True if it does
     */
    public static boolean isEntityOrDto(@Nullable ClassElement type) {
        return isEntity(type) || isDto(type);
    }

    /**
     * Does the given type have an {@link MappedEntity}.
     * @param type The type
     * @return True if it does
     */
    public static boolean isEntity(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return !type.isArray() && type.hasStereotype(MappedEntity.class);
    }

    /**
     * Checks if the given type is an entity of the specified type.
     *
     * A type is considered an entity if it is annotated with {@link MappedEntity} and is not an array.
     * The type is considered to be of the specified entity type if it is the same type or a subtype of the entity type.
     *
     * @param type The type to check. May be null.
     * @param entityType The expected entity type. Must not be null.
     * @return true if the type is an entity of the given type, false otherwise.
     */
    public static boolean isEntityOfType(@Nullable ClassElement type, @NonNull ClassElement entityType) {
        if (type == null) {
            return false;
        }
        if (type.isArray() || !type.hasStereotype(MappedEntity.class)) {
            return false;
        }
        // Ensure the entity matches the expected type
        return type.equals(entityType) || type.isAssignable(entityType);
    }

    /**
     * Checks if the given type is an iterable (or array) of entities of the specified type.
     *
     * A type is considered an iterable of entities if it is an array or implements {@link Iterable} and its element type
     * is an entity of the given type.
     *
     * @param type The type to check. May be null.
     * @param entityType The expected entity type. Must not be null.
     * @return true if the type is an iterable of entities of the given type, false otherwise.
     */
    public static boolean isIterableOfEntityType(@Nullable ClassElement type, @NonNull ClassElement entityType) {
        if (type == null) {
            return false;
        }
        ClassElement actualElementType = null;
        if (type.isArray() && isEntity(type.fromArray())) {
            actualElementType = type.fromArray();
        }
        if (actualElementType == null) {
            actualElementType = type.getFirstTypeArgument().orElse(null);
        }
        if (actualElementType == null) {
            return false;
        }
        return isEntityOfType(actualElementType, entityType);
    }

//    /**
//     * Does the given type have an {@link MappedEntity}.
//     * @param parameterElement The type
//     * @return True if it does
//     */
//    public static boolean isEntity(@Nullable ParameterElement parameterElement) {
//        if (parameterElement == null || parameterElement.getGenericType().isArray()) {
//            return false;
//        }
//        return
//    }

    /**
     * Does the given type have an {@link Introspected}.
     * @param type The type
     * @return True if it does
     */
    public static boolean isDto(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.hasStereotype(Introspected.class);
    }

    /**
     * Does the given type have a first argument annotated with {@link MappedEntity}.
     * @param type The type
     * @return True if it does
     */
    public static boolean hasPersistedTypeArgument(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.getFirstTypeArgument().map(TypeUtils::isEntity).orElse(false);
    }

    /**
     * Does the method return an object convertible to a number.
     *
     * @param methodElement The method element
     * @return True if it does
     */
    public static boolean doesMethodProducesANumber(MethodElement methodElement) {
        return isNumber(getMethodProducingItemType(methodElement));
    }

    /**
     * Does the method element return void.
     * @param methodElement The method element
     * @return True if it returns void
     */
    public static boolean doesReturnVoid(MethodElement methodElement) {
        ClassElement producingItemType = getMethodProducingItemType(methodElement);
        return producingItemType == null || isVoid(producingItemType);
    }

    @Nullable
    public static ClassElement getMethodProducingItemType(MethodElement methodElement) {
        ClassElement returnType = methodElement.getGenericReturnType();
        if (isReactiveOrFuture(returnType)) {
            returnType = returnType.getFirstTypeArgument().orElse(null);
        } else if (methodElement.isSuspend()) {
            returnType = getKotlinCoroutineProducedType(methodElement);
        }
        return returnType;
    }

    /**
     * Does the given method element return boolean.
     * @param methodElement The method element
     * @return True if it does
     */
    public static boolean doesMethodProducesABoolean(MethodElement methodElement) {
        return isBoolean(getMethodProducingItemType(methodElement));
    }

    /**
     * Is the type a container type such as a collection etc.
     * @param type The type
     * @return True if is
     */
    public static boolean isContainerType(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.isAssignable(Iterable.class) ||
                type.isAssignable(Stream.class) ||
                type.isAssignable(Slice.class) ||
                isReactiveType(type) ||
                type.isAssignable(Optional.class) ||
                isFutureType(type);

    }

    /**
     * Is the type a reactive type.
     * @param type The type
     * @return True if is
     */
    public static boolean isReactiveType(@Nullable ClassElement type) {
        return type != null && (type.isAssignable(Publisher.class)
                || type.getPackageName().equals("io.reactivex.rxjava3.core")
                || type.getPackageName().startsWith("kotlinx.coroutines.flow"));
    }

    /**
     * Is the type a future type.
     * @param type The type
     * @return True if is
     */
    public static boolean isFutureType(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.isAssignable(CompletionStage.class) ||
                type.isAssignable(Future.class);
    }

    /**
     * Is the type a future type.
     * @param type The type
     * @return True if is
     */
    public static boolean isReactiveOrFuture(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return isReactiveType(type) || isFutureType(type);
    }

    /**
     * Is the reactive type a single-result type, i.e. emits at most one item.
     * <p>
     * A reactive type is considered single-result if it meets any of the following conditions:
     * <ul>
     *   <li>has the {@link io.micronaut.core.async.annotation.SingleResult} stereotype</li>
     *   <li>is {@code reactor.core.publisher.Mono}</li>
     *   <li>is {@code io.reactivex.rxjava3.core.Single}</li>
     * </ul>
     * @param type The type
     * @return True if is a single-result reactive type
     */
    public static boolean isReactiveSingleResult(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.hasStereotype(SingleResult.class)
            || type.isAssignable("io.reactivex.rxjava3.core.Single")
            || type.isAssignable("reactor.core.publisher.Mono");
    }

    /**
     * Is the type a number.
     * @param type The type
     * @return True if is a number
     */
    public static boolean isNumber(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        if (type.isPrimitive()) {
            return ClassUtils.getPrimitiveType(type.getName()).map(aClass ->
                    Number.class.isAssignableFrom(ReflectionUtils.getWrapperType(aClass))
            ).orElse(false);
        } else {
            return type.isAssignable(Number.class);
        }
    }

    /**
     * Is the type a number.
     * @param type The type
     * @return True if is a number
     */
    public static boolean isComparable(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.isAssignable(Comparable.class) || isNumber(type) || isBoolean(type) || isPeriod(type);
    }

    /**
     * Is the type a period.
     * @param type The type
     * @return True if is a period
     * @since 5.0
     */
    public static boolean isPeriod(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.isAssignable(Period.class);
    }

    /**
     * Is the type a string.
     * @param type The type
     * @return True if is a number
     */
    public static boolean isTextual(@Nullable ClassElement type) {
        if (type == null) {
            return false;
        }
        return type.isAssignable(CharSequence.class);
    }

    /**
     * Is the type void.
     * @param type The type
     * @return True if is void
     */
    public static boolean isVoid(@Nullable ClassElement type) {
        return type != null && (type.isAssignable(Void.class) || type.isAssignable(void.class) || type.getName().equals("kotlin.Unit"));
    }

    /**
     * Is the type a boolean.
     * @param type The type
     * @return True if is a boolean
     */
    public static boolean isBoolean(@Nullable ClassElement type) {
        return type != null &&
                (type.isAssignable(Boolean.class) || (type.isPrimitive() && type.getName().equals("boolean")));
    }

    /**
     * Returns true if the return type is considered valid for batch update operations likes deletes and updates.
     * @param methodElement The method element
     * @return True if is valid
     */
    public static boolean isValidBatchUpdateReturnType(MethodElement methodElement) {
        return doesReturnVoid(methodElement) || doesMethodProducesANumber(methodElement);
    }

    /**
     * Checks whether the return type is supported.
     *
     * @param matchContext The match context
     * @return True if it is supported
     */
    public static boolean isValidCountReturnType(MatchContext matchContext) {
        return TypeUtils.doesMethodProducesANumber(matchContext.getMethodElement());
    }

    /**
     * Checks whether the return type is supported.
     *
     * @param methodElement The method
     * @return True if it is supported
     */
    public static boolean doesMethodProducesIterableOfAnEntityOrDto(MethodElement methodElement) {
        ClassElement returnType = methodElement.getGenericReturnType();
        if (TypeUtils.isReactiveType(returnType)) {
            ClassElement type = methodElement.getGenericReturnType().getFirstTypeArgument().orElse(null);
            return TypeUtils.isEntityOrDto(type);
        }
        if (TypeUtils.isFutureType(returnType)) {
            returnType = returnType.getFirstTypeArgument().orElse(null);
            if (returnType != null && returnType.isAssignable(Iterable.class)) {
                // TODO:
                //  <S extends T> CompletableFuture<? extends Iterable<S>> findAll
                // getFirstTypeArgument of the Iterable is also Iterable ???
                return true;
            }
        }
        if (methodElement.isSuspend()) {
            returnType = TypeUtils.getKotlinCoroutineProducedType(methodElement);
        }
        return TypeUtils.isIterableOfEntity(returnType) || TypeUtils.isIterableOfDto(returnType);
    }

    /**
     * Checks whether the return type is supported.
     *
     * @param methodElement The method
     * @return True if it is supported
     */
    public static boolean doesMethodProducesIterable(MethodElement methodElement) {
        ClassElement returnType = methodElement.getGenericReturnType();
        if (TypeUtils.isReactiveType(returnType)) {
            return true;
        }
        if (TypeUtils.isFutureType(returnType)) {
            returnType = returnType.getFirstTypeArgument().orElse(null);
            return returnType != null && returnType.isAssignable(Iterable.class);
        }
        if (methodElement.isSuspend()) {
            returnType = TypeUtils.getKotlinCoroutineProducedType(methodElement);
        }
        return returnType != null && returnType.isAssignable(Iterable.class);
    }

    /**
     * Checks whether the return type is supported.
     *
     * @param methodElement The method
     * @return True if it is supported
     */
    public static boolean doesMethodProducesAnEntityIterableOfAnEntity(MethodElement methodElement) {
        ClassElement returnType = methodElement.getGenericReturnType();
        if (TypeUtils.isReactiveType(returnType)) {
            ClassElement type = methodElement.getGenericReturnType().getFirstTypeArgument().orElse(null);
            return TypeUtils.isEntity(type);
        }
        if (TypeUtils.isFutureType(returnType)) {
            returnType = returnType.getFirstTypeArgument().orElse(null);
            if (returnType != null && returnType.isAssignable(Iterable.class)) {
                // TODO:
                //  <S extends T> CompletableFuture<? extends Iterable<S>> findAll
                // getFirstTypeArgument of the Iterable is also Iterable ???
                return true;
            }
        }
        if (methodElement.isSuspend()) {
            returnType = TypeUtils.getKotlinCoroutineProducedType(methodElement);
        }
        return TypeUtils.isEntity(returnType) || TypeUtils.isIterableOfEntity(returnType);
    }

    /**
     * Whether the given type is Object.
     * @param type The type
     * @return True if it is Object
     */
    public static boolean isObjectClass(ClassElement type) {
        return type != null && type.getName().equals(Object.class.getName());
    }

    /**
     * Compute the data type for the given parameter.
     * @param parameter The parameter
     * @return The data type
     */
    public static Optional<DataType> resolveDataType(ParameterElement parameter) {
        ClassElement genericType = parameter.getGenericType();
        Objects.requireNonNull(genericType);
        if (TypeUtils.isEntityContainerType(genericType) || genericType.hasStereotype(MappedEntity.class)) {

            if (DataAnnotationUtils.hasJsonEntityRepresentationAnnotation(genericType)) {
                return Optional.of(DataType.JSON);
            }

            return Optional.of(DataType.ENTITY);
        }
        return parameter.enumValue(TypeDef.class, "type", DataType.class);
    }

    /**
     * Resolve the converter for the given type.
     * @param type The type
     * @param dataConverters Configured data converters
     * @return The data type
     */
    public static @Nullable String resolveDataConverter(ClassElement type, Map<String, String> dataConverters) {
        Optional<String> explicitConverter = type.stringValue(TypeDef.class, "converter");
        return explicitConverter.orElseGet(() -> dataConverters.keySet()
            .stream()
            .filter(type::isAssignable)
            .findFirst().orElse(null));
    }

    /**
     * Compute the data type for the given type.
     * @param type The type
     * @param dataTypes Configured data types
     * @return The data type
     */
    public static DataType resolveDataType(ClassElement type, Map<String, DataType> dataTypes) {
        // Not cached: the result depends on the configured data types and on the compiled sources (@TypeDef, @MappedEntity)
        DataType primitiveDataType = resolvePrimitiveDataType(type);
        if (primitiveDataType != null) {
            return primitiveDataType;
        }

        Optional<DataType> explicitType = type.getValue(TypeDef.class, "type", DataType.class);
        if (explicitType.isPresent()) {
            return explicitType.get();
        }

        if (type.isEnum()) {
            return DataType.STRING;
        }

        if (type.hasStereotype(MappedEntity.class)) {
            return DataType.ENTITY;
        }

        DataType dataType = type.isArray() ? resolveArrayDataType(type) : STANDARD_DATA_TYPES.get(type.getName());
        if (dataType != null) {
            return dataType;
        }

        dataType = resolveJavaBasicDataType(type);
        if (dataType != null) {
            return dataType;
        }

        dataType = resolveAssignableDataType(type);
        if (dataType != null) {
            return dataType;
        }

        for (Map.Entry<String, DataType> entry : dataTypes.entrySet()) {
            if (type.isAssignable(entry.getKey())) {
                return entry.getValue();
            }
        }
        if (ClassUtils.isJavaBasicType(type.getName())) {
            return DataType.STRING;
        }
        return DataType.OBJECT;
    }

    @Nullable
    private static DataType resolvePrimitiveDataType(ClassElement type) {
        String typeName = type.getName();
        if (type.isPrimitive()) {
            DataType primitiveDataType = (type.isArray() ? PRIMITIVE_ARRAY_DATA_TYPES : PRIMITIVE_DATA_TYPES).get(typeName);
            if (primitiveDataType != null) {
                return primitiveDataType;
            }
        }
        if (type.isPrimitive() || typeName.startsWith("java.lang")) {
            Class<?> primitiveType = ClassUtils.getPrimitiveType(typeName).orElse(null);
            if (primitiveType != null && primitiveType != void.class) {
                String wrapperName = ReflectionUtils.getWrapperType(primitiveType).getSimpleName().toUpperCase(Locale.ENGLISH);
                if (type.isArray()) {
                    wrapperName += "_ARRAY";
                }
                return DataType.valueOf(wrapperName);
            }
        }
        return null;
    }

    @Nullable
    private static DataType resolveArrayDataType(ClassElement type) {
        if (type.isAssignable(String.class)) {
            return DataType.STRING_ARRAY;
        }
        if (type.isAssignable(UUID.class)) {
            return DataType.UUID_ARRAY;
        }
        if (type.isAssignable(Short.class)) {
            return DataType.SHORT_ARRAY;
        }
        if (type.isAssignable(Integer.class)) {
            return DataType.INTEGER_ARRAY;
        }
        if (type.isAssignable(Long.class)) {
            return DataType.LONG_ARRAY;
        }
        if (type.isAssignable(Float.class)) {
            return DataType.FLOAT_ARRAY;
        }
        if (type.isAssignable(Double.class)) {
            return DataType.DOUBLE_ARRAY;
        }
        if (type.isAssignable(Character.class)) {
            return DataType.CHARACTER_ARRAY;
        }
        if (type.isAssignable(Boolean.class)) {
            return DataType.BOOLEAN_ARRAY;
        }
        return null;
    }

    @Nullable
    private static DataType resolveJavaBasicDataType(ClassElement type) {
        try {
            if (ClassUtils.isJavaBasicType(type.getName())) {
                Class<?> pt = ClassUtils.getPrimitiveType(type.getName()).orElse(null);
                if (pt != null) {
                    String wrapperName = ReflectionUtils.getWrapperType(pt).getSimpleName();
                    return DataType.valueOf(wrapperName.toUpperCase(Locale.ENGLISH));
                }
                return DataType.valueOf(type.getSimpleName().toUpperCase(Locale.ENGLISH));
            }
        } catch (IllegalArgumentException e) {
            // ignore
        }
        return null;
    }

    @Nullable
    private static DataType resolveDateTimeDataType(ClassElement type) {
        if (type.isAssignable(Temporal.class)) {
            if (type.isAssignable(ChronoLocalDate.class) || type.isAssignable(Year.class) || type.isAssignable(YearMonth.class)) {
                return DataType.DATE;
            }
            return DataType.TIMESTAMP;
        }
        if (type.isAssignable(Date.class)) {
            if (type.isAssignable(Time.class)) {
                return DataType.TIME;
            }
            if (type.isAssignable(Timestamp.class)) {
                return DataType.TIMESTAMP;
            }
            return DataType.DATE;
        }
        return null;
    }

    @Nullable
    private static DataType resolveAssignableDataType(ClassElement type) {
        if (type.isAssignable(CharSequence.class)) {
            return DataType.STRING;
        }
        if (type.isAssignable(BigDecimal.class) || type.isAssignable(BigInteger.class)) {
            return DataType.BIGDECIMAL;
        }
        DataType dateTimeDataType = resolveDateTimeDataType(type);
        if (dateTimeDataType != null) {
            return dateTimeDataType;
        }
        if (type.isAssignable(UUID.class)) {
            return DataType.UUID;
        }
        for (Class<?> stringConvertibleType : STRING_CONVERTIBLE_TYPES) {
            if (type.isAssignable(stringConvertibleType)) {
                return DataType.STRING;
            }
        }
        return null;
    }

    /**
     * Return true if the left type is compatible or can be assigned to the right type.
     * @param leftType The left type
     * @param rightType The right type
     * @return True if they are
     */
    public static boolean areTypesCompatible(ClassElement leftType, ClassElement rightType) {
        if (leftType == null || rightType == null) {
            return false;
        }
        String rightTypeName = rightType.getName();
        if (leftType.getName().equals(rightTypeName)) {
            return true;
        }
        if (leftType.isAssignable(rightTypeName) || rightType.isAssignable(leftType.getName())) {
            return true;
        }
        if (getTypeName(leftType).equals(getTypeName(rightType))) {
            return true;
        }
        if (isNumber(leftType) && isNumber(rightType)) {
            return true;
        } else {
            return isBoolean(leftType) && isBoolean(rightType);
        }
    }

    /**
     * Return the type for the given class element, wrapping primitives types if necessary.
     * @param type The type
     * @return The ID type
     */
    public static String getTypeName(ClassElement type) {
        String typeName = type.getName();
        return ClassUtils.getPrimitiveType(typeName).map(t ->
            ReflectionUtils.getWrapperType(t).getName()
        ).orElse(typeName);
    }
}
