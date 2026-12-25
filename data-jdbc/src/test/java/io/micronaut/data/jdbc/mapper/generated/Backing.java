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

import io.micronaut.data.annotation.Embeddable;
import io.micronaut.data.annotation.Relation;
import org.jspecify.annotations.Nullable;

/**
 * An embeddable referring back to the entity embedding it: the general mapper wires the owner being read.
 */
@Embeddable
public class Backing {

    private String label;
    @Nullable
    @Relation(Relation.Kind.MANY_TO_ONE)
    private Backed owner;

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    @Nullable
    public Backed getOwner() {
        return owner;
    }

    public void setOwner(@Nullable Backed owner) {
        this.owner = owner;
    }
}
