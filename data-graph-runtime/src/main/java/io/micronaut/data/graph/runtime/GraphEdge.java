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
package io.micronaut.data.graph.runtime;

import io.micronaut.core.annotation.Experimental;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * A relationship read from a graph database, independent of the driver.
 *
 * @param id         The identifier the database assigned to the relationship
 * @param type       The relationship type
 * @param startId    The identifier of the start node
 * @param endId      The identifier of the end node
 * @param properties The properties
 * @param numericId  The numeric identifier of the relationship, if the database has one besides {@code id}
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
public record GraphEdge(Object id, String type, Object startId, Object endId, Map<String, Object> properties, @Nullable Long numericId) {

    /**
     * A relationship whose identifier is the only one the database has.
     *
     * @param id         The identifier the database assigned to the relationship
     * @param type       The relationship type
     * @param startId    The identifier of the start node
     * @param endId      The identifier of the end node
     * @param properties The properties
     */
    public GraphEdge(Object id, String type, Object startId, Object endId, Map<String, Object> properties) {
        this(id, type, startId, endId, properties, null);
    }
}
