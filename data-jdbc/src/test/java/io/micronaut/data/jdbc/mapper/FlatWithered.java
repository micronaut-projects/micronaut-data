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

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Version;
import org.jspecify.annotations.Nullable;

/**
 * A flat entity whose creator takes the version but starts every instance at zero, and whose read-only version has
 * a wither accepting the stored value: the general mapper applies it through {@code withValue}, which calls the
 * wither, so the mappers yield a copy holding the stored version.
 */
@MappedEntity("flat_withered")
public class FlatWithered {

    @Id
    @Nullable
    private Long id;
    @Version
    private final long version;
    private String name;

    public FlatWithered(@Nullable Long id, long version, String name) {
        this.id = id;
        this.version = 0L;
        this.name = name;
    }

    private FlatWithered(@Nullable Long id, long version, String name, boolean kept) {
        this.id = id;
        this.version = version;
        this.name = name;
    }

    @Nullable
    public Long getId() {
        return id;
    }

    public void setId(@Nullable Long id) {
        this.id = id;
    }

    public long getVersion() {
        return version;
    }

    public FlatWithered withVersion(long version) {
        return new FlatWithered(id, version, name, true);
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
