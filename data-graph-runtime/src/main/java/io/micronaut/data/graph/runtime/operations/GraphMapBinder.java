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

import io.micronaut.core.convert.ConversionContext;
import io.micronaut.core.type.Argument;
import io.micronaut.data.graph.model.query.builder.CypherQueryBuilder;
import io.micronaut.data.graph.runtime.GraphEntityMapper;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.QueryParameterBinding;
import io.micronaut.data.model.runtime.RuntimeAssociation;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.RuntimePersistentProperty;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import io.micronaut.data.runtime.operations.internal.query.BindableParametersStoredQuery;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Map;

/**
 * Collects bound parameters into a map keyed by parameter name.
 *
 * @author graemerocher
 * @since 5.3.0
 */
final class GraphMapBinder implements BindableParametersStoredQuery.Binder {

    private final RuntimeEntityRegistry runtimeEntityRegistry;
    private final GraphEntityMapper mapper;
    private final AttributeConverterRegistry attributeConverterRegistry;
    private final Map<String, Object> parameters;
    private int index;

    GraphMapBinder(RuntimeEntityRegistry runtimeEntityRegistry,
                   GraphEntityMapper mapper,
                   AttributeConverterRegistry attributeConverterRegistry,
                   Map<String, Object> parameters) {
        this.runtimeEntityRegistry = runtimeEntityRegistry;
        this.mapper = mapper;
        this.attributeConverterRegistry = attributeConverterRegistry;
        this.parameters = parameters;
    }

    @Override
    public Object autoPopulateRuntimeProperty(RuntimePersistentProperty<?> persistentProperty, @Nullable Object previousValue) {
        return runtimeEntityRegistry.autoPopulateRuntimeProperty(persistentProperty, previousValue);
    }

    @Override
    public @Nullable Object convert(@Nullable Object value, @Nullable RuntimePersistentProperty<?> property) {
        if (value == null || property == null) {
            return value;
        }
        if (property instanceof RuntimeAssociation<?> association && !association.isEmbedded()) {
            @SuppressWarnings("unchecked")
            RuntimePersistentEntity<Object> associated = (RuntimePersistentEntity<Object>) association.getAssociatedEntity();
            if (associated.getIntrospection().getBeanType().isInstance(value)) {
                return mapper.persistedIdentity(associated, value);
            }
            return value;
        }
        return mapper.persistedValue(property, value);
    }

    @Override
    public @Nullable Object convert(@Nullable Class<?> converterClass, @Nullable Object value, @Nullable Argument<?> argument) {
        if (converterClass == null) {
            return value;
        }
        AttributeConverter<Object, Object> converter = attributeConverterRegistry.getConverter(converterClass);
        return converter.convertToPersistedValue(value, argument == null ? ConversionContext.DEFAULT : ConversionContext.of(argument));
    }

    @Override
    public void bindOne(QueryParameterBinding binding, @Nullable Object value) {
        parameters.put(name(binding), mapper.encode(value));
        index++;
    }

    @Override
    public void bindMany(QueryParameterBinding binding, Collection<Object> values) {
        parameters.put(name(binding), mapper.encode(values));
        index++;
    }

    @Override
    public int currentIndex() {
        return index;
    }

    private String name(QueryParameterBinding binding) {
        String name = binding.getName();
        return name == null ? CypherQueryBuilder.PARAMETER_PREFIX + index : name;
    }
}
