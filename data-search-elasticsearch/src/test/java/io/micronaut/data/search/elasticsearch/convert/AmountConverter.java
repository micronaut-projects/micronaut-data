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
package io.micronaut.data.search.elasticsearch.convert;

import io.micronaut.core.convert.ConversionContext;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

/**
 * Stores an {@link Amount} as the string {@code cents:<n>}.
 */
@Singleton
public class AmountConverter implements AttributeConverter<Amount, String> {

    private static final String PREFIX = "cents:";

    @Override
    public @Nullable String convertToPersistedValue(@Nullable Amount entityValue, ConversionContext context) {
        return entityValue == null ? null : PREFIX + entityValue.cents();
    }

    @Override
    public @Nullable Amount convertToEntityValue(@Nullable String persistedValue, ConversionContext context) {
        return persistedValue == null ? null : new Amount(Long.parseLong(persistedValue.substring(PREFIX.length())));
    }
}
