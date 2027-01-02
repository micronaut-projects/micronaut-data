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

import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.model.DataType;
import org.jspecify.annotations.Nullable;

/**
 * A flat entity with a property of a domain type stored as a UUID.
 */
@MappedEntity("flat_tagged")
public class FlatTagged {

    @Id
    @GeneratedValue
    private Long id;

    @Nullable
    @MappedProperty(type = DataType.UUID)
    private FlatTag tag;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @Nullable
    public FlatTag getTag() {
        return tag;
    }

    public void setTag(@Nullable FlatTag tag) {
        this.tag = tag;
    }
}
