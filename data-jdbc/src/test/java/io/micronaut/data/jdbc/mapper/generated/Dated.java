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

import io.micronaut.core.annotation.Creator;
import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.io.IOException;
import java.sql.Timestamp;
import java.util.Date;

/**
 * An entity whose creator takes a {@code java.util.Date} while the column is read as a {@code java.sql.Timestamp}:
 * an overload taking the timestamp, and declaring a checked exception, must not be the one the generated call
 * binds to.
 */
@MappedEntity("generated_dated")
public class Dated {

    @Id
    @GeneratedValue
    private Long id;
    private final Date at;

    @Creator
    public Dated(Date at) {
        this.at = at;
    }

    public Dated(Timestamp at) throws IOException {
        throw new IOException("the overload the local's type would select");
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Date getAt() {
        return at;
    }
}
