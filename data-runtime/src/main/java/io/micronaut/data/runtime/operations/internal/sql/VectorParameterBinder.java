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
package io.micronaut.data.runtime.operations.internal.sql;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.DataType;
import io.micronaut.data.model.runtime.convert.DataAccessType;
import io.micronaut.data.model.runtime.convert.DatabaseType;
import io.micronaut.data.model.runtime.convert.vector.VectorTypeConverter;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.vector.SparseVector;
import io.micronaut.data.model.vector.Vector;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Internal strategy for adapting vector values to SQL bind parameters.
 *
 * <p>The binder selects an appropriate {@link VectorTypeConverter} for the active dialect
 * and vector shape (dense or sparse), and returns a {@link PreparedParameter} used by
 * repository operations during statement binding.</p>
 *
 * @since 5.0.0
 */
@Internal
sealed interface VectorParameterBinder permits VectorParameterBinder.DefaultVectorParameterBinder {

    /**
     * Adapts vector-typed values into bindable statement parameters for a specific dialect.
     *
     * @param dialect The active SQL dialect
     * @param dataType The Micronaut Data type before vector adaptation
     * @param value The runtime value to bind
     * @return Prepared parameter containing final bind data type and value
     */
    PreparedParameter bind(Dialect dialect, DataType dataType, @Nullable Object value);

    /**
     * Creates the default vector binder using discovered vector type converters.
     *
     * @param vectorTypeConverters available vector type converters
     * @return vector parameter binder
     */
    static VectorParameterBinder create(Collection<VectorTypeConverter<?>> vectorTypeConverters) {
        return new DefaultVectorParameterBinder(vectorTypeConverters);
    }

    /**
     * Creates the default vector binder using the discovered vector type converters for one driver API.
     * Converters declaring another {@link DataAccessType} are ignored.
     *
     * @param vectorTypeConverters available vector type converters
     * @param dataAccessType the driver API of the operations, or {@code null} to use all converters
     * @return vector parameter binder
     * @since 5.3.0
     */
    static VectorParameterBinder create(Collection<VectorTypeConverter<?>> vectorTypeConverters, @Nullable DataAccessType dataAccessType) {
        if (dataAccessType == null) {
            return create(vectorTypeConverters);
        }
        return new DefaultVectorParameterBinder(vectorTypeConverters.stream()
            .filter(converter -> VectorTypeConverter.supports(converter, dataAccessType))
            .toList());
    }

    /**
     * Final prepared parameter descriptor used by statement binding.
     *
     * @param dataType final bind data type
     * @param value final bind value
     */
    record PreparedParameter(DataType dataType, @Nullable Object value) {
    }

    /**
     * Default vector binder implementation.
     */
    final class DefaultVectorParameterBinder implements VectorParameterBinder {

        private final Map<DatabaseType, List<VectorTypeConverter<?>>> converterByDatabaseType = new EnumMap<>(DatabaseType.class);
        // The selection depends only on the database and the runtime class of the vector, so it is resolved once per
        // pair instead of on every bind
        private final Map<SelectionKey, Selection> writeConverters = new ConcurrentHashMap<>();

        DefaultVectorParameterBinder(Collection<VectorTypeConverter<?>> vectorTypeConverters) {
            for (VectorTypeConverter<?> vectorTypeConverter : vectorTypeConverters) {
                List<VectorTypeConverter<?>> converters = converterByDatabaseType.computeIfAbsent(vectorTypeConverter.databaseType(), ignored -> new ArrayList<>());
                for (VectorTypeConverter<?> existing : converters) {
                    if (isConflicting(existing, vectorTypeConverter)) {
                        throw new IllegalStateException("Multiple VectorTypeConverter beans registered for database "
                            + vectorTypeConverter.databaseType() + ": "
                            + existing.getClass().getName() + " and " + vectorTypeConverter.getClass().getName());
                    }
                }
                converters.add(vectorTypeConverter);
            }
        }

        @Override
        public PreparedParameter bind(Dialect dialect, DataType dataType, @Nullable Object value) {
            if (dataType != DataType.OBJECT || !(value instanceof Vector vector)) {
                return new PreparedParameter(dataType, value);
            }
            VectorTypeConverter<?> vectorTypeConverter = selectWriteConverter(DatabaseType.from(dialect), vector);
            if (vectorTypeConverter != null) {
                return new PreparedParameter(dataType, vectorTypeConverter.convert(vector));
            }
            return new PreparedParameter(dataType, value);
        }

        private @Nullable VectorTypeConverter<?> selectWriteConverter(DatabaseType databaseType, Vector vector) {
            SelectionKey key = new SelectionKey(databaseType, vector.getClass());
            Selection selection = writeConverters.get(key);
            if (selection == null) {
                selection = writeConverters.computeIfAbsent(key, k -> new Selection(resolveWriteConverter(k.databaseType(), k.vectorType())));
            }
            return selection.converter();
        }

        private @Nullable VectorTypeConverter<?> resolveWriteConverter(DatabaseType databaseType, Class<?> vectorType) {
            List<VectorTypeConverter<?>> converters = converterByDatabaseType.get(databaseType);
            if (converters == null || converters.isEmpty()) {
                return null;
            }
            // Prefers a converter whose sparse support matches, then the most specific supported type, whatever the
            // order of the beans: for example, the binary converter over a generic converter of Vector
            boolean sparseValue = SparseVector.class.isAssignableFrom(vectorType);
            VectorTypeConverter<?> selected = null;
            Class<?> selectedType = null;
            boolean selectedSparse = false;
            for (VectorTypeConverter<?> converter : converters) {
                Class<?> supportedType = mostSpecificSupportedType(converter, vectorType);
                if (supportedType == null) {
                    continue;
                }
                boolean sparseMatches = converter.isSparseSupported() == sparseValue;
                if (selectedType == null
                    || sparseMatches && !selectedSparse
                    || sparseMatches == selectedSparse && supportedType != selectedType && selectedType.isAssignableFrom(supportedType)) {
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

        /**
         * The inputs of a converter selection.
         *
         * @param databaseType the database
         * @param vectorType the runtime class of the vector
         */
        private record SelectionKey(DatabaseType databaseType, Class<?> vectorType) {
        }

        /**
         * A cached selection, which holds no converter when none fits.
         *
         * @param converter the selected converter, or {@code null}
         */
        private record Selection(@Nullable VectorTypeConverter<?> converter) {
        }
    }
}
