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
import io.micronaut.data.jdbc.mapper.generated.hidden.Hidden;

/**
 * An entity associated with a target it cannot instantiate from its package: no mapper.
 */
@MappedEntity("generated_hidden_owner")
public class HiddenOwner {

    @Id
    @GeneratedValue
    private Long id;
    @Nullable
    @Relation(Relation.Kind.MANY_TO_ONE)
    private Hidden hidden;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Nullable
    public Hidden getHidden() {
        return hidden;
    }

    public void setHidden(@Nullable Hidden hidden) {
        this.hidden = hidden;
    }
}
