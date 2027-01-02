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

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.jdbc.mapper.generated.hidden.Tint;

/**
 * An entity embedding a value from another package whose column type that package keeps to itself: no mapper.
 */
@MappedEntity("generated_tinted_owner")
public class TintedOwner {

    @Id
    @GeneratedValue
    private Long id;
    @Nullable
    @Relation(Relation.Kind.EMBEDDED)
    private Tint tint;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Nullable
    public Tint getTint() {
        return tint;
    }

    public void setTint(@Nullable Tint tint) {
        this.tint = tint;
    }
}
