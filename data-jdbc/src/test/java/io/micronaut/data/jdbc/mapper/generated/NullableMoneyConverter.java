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
package io.micronaut.data.jdbc.mapper.generated;

import io.micronaut.core.convert.ConversionContext;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

/**
 * A converter that tells a NULL from a zero: the index reader hands the general mapper {@code null} for a NULL in
 * a primitive column, and the generated mapper must hand the same.
 */
@Singleton
public class NullableMoneyConverter implements AttributeConverter<Money, Long> {

    @Override
    @Nullable
    public Long convertToPersistedValue(@Nullable Money entityValue, ConversionContext context) {
        return entityValue == null ? null : entityValue.cents();
    }

    @Override
    @Nullable
    public Money convertToEntityValue(@Nullable Long persistedValue, ConversionContext context) {
        return persistedValue == null ? null : new Money(persistedValue);
    }
}
