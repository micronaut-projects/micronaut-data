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
package io.micronaut.data.graph.runtime.age;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.graph.model.query.builder.AgeStatements;
import io.micronaut.data.graph.runtime.GraphEdge;
import io.micronaut.data.graph.runtime.GraphJsonValues;
import io.micronaut.data.graph.runtime.GraphNode;
import io.micronaut.json.JsonMapper;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the values of Apache AGE result columns, which {@link AgeStatements#readingJson(String)} turns into JSON.
 * The JSON form of a vertex is an object with exactly the members {@code id}, {@code label} and {@code properties},
 * and that of an edge also has {@code start_id} and {@code end_id}: such objects are read as {@link GraphNode} and
 * {@link GraphEdge}. A path is a list of its vertices and edges.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class AgeValues {

    private static final String ID = "id";
    private static final String LABEL = "label";
    private static final String PROPERTIES = "properties";
    private static final String START_ID = "start_id";
    private static final String END_ID = "end_id";
    private static final Set<String> VERTEX = Set.of(ID, LABEL, PROPERTIES);
    private static final Set<String> EDGE = Set.of(ID, LABEL, PROPERTIES, START_ID, END_ID);

    private AgeValues() {
    }

    /**
     * Reads the JSON text of a result column.
     *
     * @param jsonMapper The JSON mapper
     * @param json       The text, or null for SQL NULL
     * @return The value: null, String, Boolean, Long, BigInteger, Double, List, Map, GraphNode or GraphEdge
     */
    public static @Nullable Object read(JsonMapper jsonMapper, @Nullable String json) {
        return json == null ? null : GraphJsonValues.read(jsonMapper, json, AgeValues::element);
    }

    private static Object element(Map<String, @Nullable Object> object) {
        if (!(object.get(ID) instanceof Number id) || !(object.get(LABEL) instanceof String label)
            || !(object.get(PROPERTIES) instanceof Map<?, ?> properties)) {
            return object;
        }
        if (object.keySet().equals(VERTEX)) {
            return new GraphNode(id, List.of(label), properties(properties));
        }
        if (object.keySet().equals(EDGE) && object.get(START_ID) instanceof Number start && object.get(END_ID) instanceof Number end) {
            return new GraphEdge(id, label, start, end, properties(properties));
        }
        return object;
    }

    private static Map<String, Object> properties(Map<?, ?> properties) {
        Map<String, Object> result = new LinkedHashMap<>();
        properties.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }
}
