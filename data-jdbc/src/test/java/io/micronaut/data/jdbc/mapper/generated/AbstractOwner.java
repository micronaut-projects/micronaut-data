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

/**
 * An entity associated with an abstract target: no mapper, as {@code new AbstractTarget()} would not compile.
 */
@MappedEntity("generated_abstract_owner")
public class AbstractOwner {

    @Id
    @GeneratedValue
    private Long id;
    @Nullable
    @Relation(Relation.Kind.MANY_TO_ONE)
    private AbstractTarget target;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Nullable
    public AbstractTarget getTarget() {
        return target;
    }

    public void setTarget(@Nullable AbstractTarget target) {
        this.target = target;
    }
}
