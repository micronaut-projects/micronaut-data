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
package io.micronaut.data.jdbc.mapper;

import io.micronaut.core.annotation.Creator;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import org.jspecify.annotations.Nullable;

/**
 * A record built through a static creator that omits the identity: the introspection instantiates it with the
 * creator's arguments, not the canonical constructor's, so the identity is a read-only property no mapper sets.
 *
 * @param id   The identity
 * @param name The name
 */
@MappedEntity("flat_created")
public record FlatCreated(@Id @GeneratedValue @Nullable Long id, String name) {

    @Creator
    public static FlatCreated of(String name) {
        return new FlatCreated(null, name);
    }
}
