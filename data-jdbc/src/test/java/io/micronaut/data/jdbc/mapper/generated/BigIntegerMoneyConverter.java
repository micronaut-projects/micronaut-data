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

import java.math.BigInteger;

/**
 * A converter persisting a value type as a {@code BigInteger}, which no JDBC getter returns: the persisted value
 * is converted from the {@code BigDecimal} read before the converter sees it.
 */
@Singleton
public class BigIntegerMoneyConverter implements AttributeConverter<Money, BigInteger> {

    @Override
    @Nullable
    public BigInteger convertToPersistedValue(@Nullable Money entityValue, ConversionContext context) {
        return entityValue == null ? null : BigInteger.valueOf(entityValue.cents());
    }

    @Override
    public Money convertToEntityValue(@Nullable BigInteger persistedValue, ConversionContext context) {
        return new Money(persistedValue == null ? 0L : persistedValue.longValueExact());
    }
}
