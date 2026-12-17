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
package io.micronaut.data.graph.model.query.builder;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionContext;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

/**
 * Translates a {@code LIKE} pattern bound as a method argument into a regular expression for PostgreSQL, which has no
 * atomic groups, through {@link LikePatternConverter#toPosixRegex(String, Character)}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
@Singleton
public final class PosixLikePatternConverter implements AttributeConverter<String, String> {

    @Override
    public @Nullable String convertToPersistedValue(@Nullable String entityValue, ConversionContext context) {
        return entityValue == null ? null : LikePatternConverter.toPosixRegex(entityValue, LikePatternConverter.DEFAULT_ESCAPE);
    }

    @Override
    public @Nullable String convertToEntityValue(@Nullable String persistedValue, ConversionContext context) {
        return persistedValue;
    }
}
