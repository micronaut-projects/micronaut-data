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

import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Relation;
import org.jspecify.annotations.Nullable;

/**
 * An entity whose association is a constructor argument: for a NULL foreign key the general mapper hands the
 * constructor a target built with its no-argument constructor, its identity null.
 */
@MappedEntity("generated_linked")
public class Linked {

    @Id
    @GeneratedValue
    private Long id;
    @Nullable
    @Relation(Relation.Kind.MANY_TO_ONE)
    private final LinkTarget target;

    public Linked(@Nullable LinkTarget target) {
        this.target = target;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Nullable
    public LinkTarget getTarget() {
        return target;
    }
}
