/*
 * Copyright 2017-2025 original authors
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
package io.micronaut.data.model.runtime.convert.vector.impl;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.data.annotation.VectorShape;
import io.micronaut.data.annotation.VectorStorage;
import io.micronaut.data.model.runtime.convert.DataAccessType;
import io.micronaut.data.model.runtime.convert.DatabaseType;
import io.micronaut.data.model.runtime.convert.DatabaseTypeConversionContext;
import io.micronaut.data.model.runtime.convert.SqlColumnDefinitionProvider;
import io.micronaut.data.runtime.mapper.ResultReader;
import io.micronaut.data.model.runtime.convert.ResultReaderAttributeConverter;
import io.micronaut.data.model.runtime.convert.vector.VectorTypeConverter;
import io.micronaut.data.model.vector.SparseVector;
import io.micronaut.data.model.vector.ByteVector;
import io.micronaut.data.model.vector.FloatVector;
import io.micronaut.data.model.vector.Vector;
import io.micronaut.core.type.Argument;
import jakarta.persistence.Column;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Base converter that delegates Vector conversions to a dialect-specific {@link io.micronaut.data.model.runtime.convert.vector.VectorTypeConverter} selected by DatabaseType.
 * Also exposes vendor DDL via {@link io.micronaut.data.model.runtime.convert.SqlColumnDefinitionProvider} and honors {@code @jakarta.persistence.Column(length)}.
 *
 * @param <X> The vector entity type
 * @param <Y> The persisted JDBC type
 * @author Nemanja Mikic
 * @since 5.0.0
 */
@Internal
abstract sealed class AbstractVectorAttributeConverter<X extends Vector, Y> implements ResultReaderAttributeConverter<X, Y>, SqlColumnDefinitionProvider
    permits DefaultVectorAttributeConverter,
            DefaultSparseFloatVectorAttributeConverter,
            DefaultSparseDoubleVectorAttributeConverter,
            DefaultByteVectorAttributeConverter,
            DefaultBinaryVectorAttributeConverter,
            DefaultSparseByteVectorAttributeConverter,
            DefaultFloatVectorAttributeConverter,
            DefaultDoubleVectorAttributeConverter {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractVectorAttributeConverter.class);

    protected final Map<DatabaseType, List<VectorTypeConverter<?>>> converterMap;
    private final Class<X> type;
    // The selection depends only on the database, the driver API and the runtime class of the value (the converter's
    // own type is fixed), so it is resolved once per key instead of on every row and every bind
    private final Map<SelectionKey, Selection> writeConverters = new ConcurrentHashMap<>();
    private final Map<SelectionKey, Selection> readConverters = new ConcurrentHashMap<>();
    private final Map<SelectionKey, Selection> resultSetReadConverters = new ConcurrentHashMap<>();
    private final Function<SelectionKey, Selection> writeResolver = key -> new Selection(resolveWriteConverter(key));
    private final Function<SelectionKey, Selection> readResolver = key -> new Selection(resolveReadConverter(key));
    private final Function<SelectionKey, Selection> resultSetReadResolver = key -> new Selection(resolveResultSetReadConverter(key));

    protected AbstractVectorAttributeConverter(List<VectorTypeConverter<?>> converterList, Class<X> type) {
        this.converterMap = new EnumMap<>(DatabaseType.class);
        for (VectorTypeConverter<?> converter : converterList) {
            List<VectorTypeConverter<?>> converters = converterMap.computeIfAbsent(converter.databaseType(), ignored -> new ArrayList<>());
            for (VectorTypeConverter<?> existing : converters) {
                if (isConflicting(existing, converter)) {
                    throw new IllegalStateException("Multiple VectorTypeConverter beans registered for database "
                        + converter.databaseType() + ": "
                        + existing.getClass().getName() + " and " + converter.getClass().getName());
                }
            }
            converters.add(converter);
        }
        this.type = type;
    }

    @Override
    public @Nullable Y convertToPersistedValue(@Nullable X entityValue, @NonNull ConversionContext context) {
        if (entityValue == null) {
            return null;
        }
        final DatabaseType databaseType = extractDatabaseType(context);
        if (databaseType == null) {
            // no database: a document store or a JSON mapper serializes the plain numbers
            @SuppressWarnings("unchecked")
            Y array = (Y) toNumbers(entityValue);
            return array;
        }
        VectorTypeConverter<?> vectorTypeConverter = selectWriteConverter(databaseType, extractDataAccessType(context), entityValue);
        if (vectorTypeConverter != null) {
            @SuppressWarnings("unchecked")
            Y result = (Y) vectorTypeConverter.convert(entityValue);
            return result;
        }
        throw unsupported(databaseType, extractDataAccessType(context));
    }

    @Override
    public @Nullable X convertToEntityValue(@Nullable Y persistedValue, @NonNull ConversionContext context) {
        if (persistedValue == null) {
            return null;
        }
        final DatabaseType databaseType = extractDatabaseType(context);
        if (databaseType == null) {
            return fromNumbers(persistedValue);
        }
        VectorTypeConverter<Y> vectorTypeConverter = (VectorTypeConverter<Y>) selectReadConverter(databaseType, extractDataAccessType(context), persistedValue);
        if (vectorTypeConverter != null) {
            @SuppressWarnings("unchecked")
            X result = (X) vectorTypeConverter.convert(persistedValue, (Class<Vector>) type);
            return result;
        }
        throw unsupported(databaseType, extractDataAccessType(context));
    }

    /**
     * The plain numbers of a vector, for a store without a vector type: {@code float[]} for a
     * {@link FloatVector}, {@code double[]} otherwise. Sparse vectors have no plain form.
     */
    private Object toNumbers(X entityValue) {
        if (entityValue instanceof SparseVector) {
            throw new IllegalArgumentException("Sparse vectors need a database with a vector type");
        }
        if (entityValue instanceof FloatVector floatVector) {
            return floatVector.toFloatArray();
        }
        return entityValue.toDoubleArray();
    }

    /**
     * Rebuilds a vector of the converter's type from plain numbers: an array, or a collection of numbers
     * as a JSON mapper reads it.
     */
    private X fromNumbers(Y persistedValue) {
        if (type.isInstance(persistedValue)) {
            return type.cast(persistedValue);
        }
        if (SparseVector.class.isAssignableFrom(type)) {
            throw new IllegalArgumentException("Sparse vectors need a database with a vector type");
        }
        if (type == FloatVector.class) {
            return type.cast(Vector.of(toFloats(persistedValue)));
        }
        if (type == ByteVector.class) {
            return type.cast(Vector.of(toBytes(persistedValue)));
        }
        return type.cast(Vector.of(toDoubles(persistedValue)));
    }

    /** The plain numbers of an array or a collection as doubles. */
    private static double[] toDoubles(Object persistedValue) {
        if (persistedValue instanceof double[] array) {
            return array;
        }
        if (persistedValue instanceof float[] array) {
            double[] doubles = new double[array.length];
            for (int i = 0; i < array.length; i++) {
                doubles[i] = array[i];
            }
            return doubles;
        }
        List<Number> numbers = numberElements(persistedValue);
        double[] doubles = new double[numbers.size()];
        for (int i = 0; i < doubles.length; i++) {
            doubles[i] = numbers.get(i).doubleValue();
        }
        return doubles;
    }

    private static float[] toFloats(Object persistedValue) {
        if (persistedValue instanceof float[] array) {
            return array;
        }
        if (persistedValue instanceof double[] array) {
            float[] floats = new float[array.length];
            for (int i = 0; i < array.length; i++) {
                floats[i] = (float) array[i];
            }
            return floats;
        }
        List<Number> numbers = numberElements(persistedValue);
        float[] floats = new float[numbers.size()];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = numbers.get(i).floatValue();
        }
        return floats;
    }

    private static byte[] toBytes(Object persistedValue) {
        if (persistedValue instanceof byte[] array) {
            return array;
        }
        if (persistedValue instanceof float[] array) {
            byte[] bytes = new byte[array.length];
            for (int i = 0; i < array.length; i++) {
                bytes[i] = (byte) array[i];
            }
            return bytes;
        }
        if (persistedValue instanceof double[] array) {
            byte[] bytes = new byte[array.length];
            for (int i = 0; i < array.length; i++) {
                bytes[i] = (byte) array[i];
            }
            return bytes;
        }
        List<Number> numbers = numberElements(persistedValue);
        byte[] bytes = new byte[numbers.size()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = numbers.get(i).byteValue();
        }
        return bytes;
    }

    /** The elements of a collection or a {@code Number[]}, each one a number. */
    private static List<Number> numberElements(Object persistedValue) {
        Collection<?> elements;
        if (persistedValue instanceof Collection<?> collection) {
            elements = collection;
        } else if (persistedValue instanceof Number[] array) {
            elements = Arrays.asList(array);
        } else {
            throw new IllegalArgumentException("Cannot read a vector from " + persistedValue.getClass().getName());
        }
        List<Number> numbers = new ArrayList<>(elements.size());
        for (Object element : elements) {
            if (element == null) {
                throw new IllegalArgumentException("Cannot read a vector containing a null element");
            }
            if (!(element instanceof Number number)) {
                throw new IllegalArgumentException("Cannot read a vector from " + element);
            }
            numbers.add(number);
        }
        return numbers;
    }

    @Override
    public <R, I> @Nullable Object readFromResultSet(DatabaseTypeConversionContext conversionContext,
                                           ResultReader<R, I> reader,
                                           R resultSet,
                                           I columnName) {
        VectorTypeConverter<?> vectorTypeConverter = selectResultSetReadConverter(conversionContext.getDatabaseType(), conversionContext.getDataAccessType());
        if (vectorTypeConverter != null) {
            // SQL NULL reads as null, which convertToEntityValue maps to a null property
            return reader.getRequiredValue(resultSet, columnName, vectorTypeConverter.getPersistedType());
        }
        throw unsupported(conversionContext.getDatabaseType(), conversionContext.getDataAccessType());
    }

    private static IllegalArgumentException unsupported(@Nullable DatabaseType databaseType, @Nullable DataAccessType dataAccessType) {
        return new IllegalArgumentException("Vectors aren't supported for the database " + databaseType
            + (dataAccessType == null ? "" : " with " + dataAccessType));
    }

    private static @Nullable DataAccessType extractDataAccessType(ConversionContext context) {
        if (context instanceof DatabaseTypeConversionContext databaseTypeConversionContext) {
            return databaseTypeConversionContext.getDataAccessType();
        }
        return null;
    }

    protected static @Nullable DatabaseType extractDatabaseType(ConversionContext context) {
        if (context instanceof DatabaseTypeConversionContext databaseTypeConversionContext) {
            return databaseTypeConversionContext.getDatabaseType();
        }
        return null;
    }

    private static boolean isConflicting(VectorTypeConverter<?> existing, VectorTypeConverter<?> candidate) {
        if (existing.isSparseSupported() != candidate.isSparseSupported()) {
            return false;
        }
        if (!VectorTypeConverter.supports(existing, candidate.dataAccessType())) {
            return false;
        }
        if (!existing.getPersistedType().equals(candidate.getPersistedType())) {
            return false;
        }
        for (Class<? extends Vector> existingType : existing.supportedVectorTypes()) {
            for (Class<? extends Vector> candidateType : candidate.supportedVectorTypes()) {
                if (existingType.isAssignableFrom(candidateType) || candidateType.isAssignableFrom(existingType)) {
                    return true;
                }
            }
        }
        return false;
    }

    private @Nullable VectorTypeConverter<?> selectWriteConverter(DatabaseType databaseType, @Nullable DataAccessType dataAccessType, Vector entityValue) {
        return cached(writeConverters, new SelectionKey(databaseType, dataAccessType, entityValue.getClass()), writeResolver);
    }

    /**
     * Looks the selection up in the cache, and resolves it only on a miss, so that a hit allocates nothing but the key.
     */
    private static @Nullable VectorTypeConverter<?> cached(Map<SelectionKey, Selection> cache,
                                                           SelectionKey key,
                                                           Function<SelectionKey, Selection> resolver) {
        Selection selection = cache.get(key);
        if (selection == null) {
            selection = cache.computeIfAbsent(key, resolver);
        }
        return selection.converter();
    }

    private @Nullable VectorTypeConverter<?> resolveWriteConverter(SelectionKey key) {
        List<VectorTypeConverter<?>> converters = converterMap.get(key.databaseType());
        if (converters == null || converters.isEmpty()) {
            return null;
        }
        Class<?> valueType = key.valueType();
        boolean sparseValue = SparseVector.class.isAssignableFrom(valueType);
        // rank by the declared type, so that a generic Vector property keeps its storage whatever vector it holds,
        // and only require that the converter accepts the value
        return selectConverter(converters, converter -> VectorTypeConverter.supports(converter, key.dataAccessType())
            && mostSpecificSupportedType(converter, valueType) != null, type, sparseValue);
    }

    private @Nullable VectorTypeConverter<?> selectReadConverter(DatabaseType databaseType, @Nullable DataAccessType dataAccessType, Object persistedValue) {
        return cached(readConverters, new SelectionKey(databaseType, dataAccessType, persistedValue.getClass()), readResolver);
    }

    private @Nullable VectorTypeConverter<?> resolveReadConverter(SelectionKey key) {
        List<VectorTypeConverter<?>> converters = converterMap.get(key.databaseType());
        if (converters == null || converters.isEmpty()) {
            return null;
        }
        Class<?> persistedType = key.valueType();
        boolean sparseTarget = SparseVector.class.isAssignableFrom(type);
        return selectConverter(converters, converter -> VectorTypeConverter.supports(converter, key.dataAccessType())
            && converter.getPersistedType().isAssignableFrom(persistedType), type, sparseTarget);
    }

    private @Nullable VectorTypeConverter<?> selectResultSetReadConverter(@Nullable DatabaseType databaseType, @Nullable DataAccessType dataAccessType) {
        if (databaseType == null) {
            return null;
        }
        return cached(resultSetReadConverters, new SelectionKey(databaseType, dataAccessType, type), resultSetReadResolver);
    }

    private @Nullable VectorTypeConverter<?> resolveResultSetReadConverter(SelectionKey key) {
        List<VectorTypeConverter<?>> converters = converterMap.get(key.databaseType());
        if (converters == null || converters.isEmpty()) {
            return null;
        }
        boolean sparseTarget = SparseVector.class.isAssignableFrom(type);
        return selectConverter(converters, converter -> VectorTypeConverter.supports(converter, key.dataAccessType()), type, sparseTarget);
    }

    /**
     * Selects the converter that supports the vector type, preferring one whose sparse support matches, then the one
     * with the most specific supported type, whatever the order of the beans: for example, the binary converter
     * over a generic converter of {@link Vector}.
     */
    private static @Nullable VectorTypeConverter<?> selectConverter(List<VectorTypeConverter<?>> converters,
                                                                    Predicate<VectorTypeConverter<?>> candidate,
                                                                    Class<?> vectorType,
                                                                    boolean sparse) {
        VectorTypeConverter<?> selected = null;
        Class<?> selectedType = null;
        boolean selectedSparse = false;
        for (VectorTypeConverter<?> converter : converters) {
            Class<?> supportedType = mostSpecificSupportedType(converter, vectorType);
            if (supportedType == null || !candidate.test(converter)) {
                continue;
            }
            boolean sparseMatches = converter.isSparseSupported() == sparse;
            if (selectedType == null
                || (sparseMatches && !selectedSparse)
                || (sparseMatches == selectedSparse && supportedType != selectedType && selectedType.isAssignableFrom(supportedType))) {
                selected = converter;
                selectedType = supportedType;
                selectedSparse = sparseMatches;
            }
        }
        return selected;
    }

    private static @Nullable Class<?> mostSpecificSupportedType(VectorTypeConverter<?> converter, Class<?> vectorType) {
        Class<?> mostSpecific = null;
        for (Class<? extends Vector> supportedType : converter.supportedVectorTypes()) {
            if (supportedType.isAssignableFrom(vectorType) && (mostSpecific == null || mostSpecific.isAssignableFrom(supportedType))) {
                mostSpecific = supportedType;
            }
        }
        return mostSpecific;
    }

    abstract String getOracleType();

    @Override
    public boolean supports(Argument<?> argument) {
        return type.equals(argument.getType());
    }

    @Override
    public String getColumnDefinition(Argument<?> argument, DatabaseType databaseType) {
        int dim = argument.getAnnotationMetadata()
            .intValue(VectorStorage.class, "length")
            .orElseGet(() -> argument.getAnnotationMetadata()
                .intValue(Column.class, "length")
                .orElse(-1));
        boolean hasLen = dim > 0;
        boolean sparse = VectorShape.isSparse(argument.getAnnotationMetadata());

        return switch (databaseType) {
            case ORACLE -> {
                String sparsePart = sparse ? ",SPARSE" : "";
                if (hasLen) {
                    yield "VECTOR(%d,%s%s)".formatted(dim, getOracleType(), sparsePart);
                }
                yield "VECTOR(*,%s%s)".formatted(getOracleType(), sparsePart);
            }
            case POSTGRES -> {
                if (sparse) {
                    if (hasLen) {
                        yield "sparsevec(%d)".formatted(dim);
                    }
                    yield "sparsevec";
                }
                if (hasLen) {
                    yield "vector(%d)".formatted(dim);
                }
                yield "vector";
            }
            case MYSQL -> {
                if (hasLen) {
                    yield "VECTOR(%d)".formatted(dim);
                }
                yield "VECTOR";
            }
            default -> {
                LOG.warn("Vectors aren't supported for the database {}. Falling back to VARCHAR(255) column definition.", databaseType);
                yield "VARCHAR(255)";
            }
        };
    }

    /**
     * The inputs of a converter selection.
     *
     * @param databaseType the database
     * @param dataAccessType the driver API, or {@code null} if unknown
     * @param valueType the runtime class of the value: the vector on write, the persisted value on read
     */
    private record SelectionKey(DatabaseType databaseType, @Nullable DataAccessType dataAccessType, Class<?> valueType) {
    }

    /**
     * A cached selection, which holds no converter when none fits.
     *
     * @param converter the selected converter, or {@code null}
     */
    private record Selection(@Nullable VectorTypeConverter<?> converter) {
    }
}
