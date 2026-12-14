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

import java.net.URI;

/**
 * A flat entity whose constructor lower-cases its read-only URI identity: the result is equal to the stored one
 * (a URI's host compares case-insensitively) but holds different text, so only the wither the general mapper
 * calls through {@code withValue} restores the stored text.
 */
@MappedEntity("flat_uri_keyed")
public class FlatUriKeyed {

    @Id
    private final URI id;
    private String name;

    public FlatUriKeyed(URI id, String name) {
        this.id = URI.create(id.toString().toLowerCase());
        this.name = name;
    }

    private FlatUriKeyed(URI id, String name, boolean kept) {
        this.id = id;
        this.name = name;
    }

    public URI getId() {
        return id;
    }

    public FlatUriKeyed withId(URI id) {
        return new FlatUriKeyed(id, name, true);
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
