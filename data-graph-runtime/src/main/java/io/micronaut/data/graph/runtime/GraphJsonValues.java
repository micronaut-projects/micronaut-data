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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.json.JsonMapper;
import io.micronaut.json.tree.JsonNode;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads JSON values that graph databases return, with Micronaut's {@link JsonMapper}, as standard Java objects:
 * {@link Map}, {@link List}, {@link String}, {@link Long}, {@link BigInteger}, {@link Double}, {@link Boolean} or
 * {@code null}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class GraphJsonValues {

    private static final Argument<JsonNode> JSON_NODE = Argument.of(JsonNode.class);

    private GraphJsonValues() {
    }

    /**
     * Reads a JSON value.
     *
     * @param jsonMapper The JSON mapper
     * @param json       The JSON text
     * @return The value
     */
    public static @Nullable Object read(JsonMapper jsonMapper, String json) {
        return read(jsonMapper, json, object -> object);
    }

    /**
     * Reads a JSON value, passing each object, after its members, to a function that may replace it.
     *
     * @param jsonMapper The JSON mapper
     * @param json       The JSON text
     * @param objects    Replaces an object, or returns it
     * @return The value
     */
    public static @Nullable Object read(JsonMapper jsonMapper, String json, Function<Map<String, @Nullable Object>, Object> objects) {
        JsonNode node;
        try {
            node = jsonMapper.readValue(json, JSON_NODE);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getMessage(), e);
        }
        return node == null ? null : value(node, objects);
    }

    private static @Nullable Object value(JsonNode node, Function<Map<String, @Nullable Object>, Object> objects) {
        if (node.isObject()) {
            Map<String, @Nullable Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.entries()) {
                map.put(entry.getKey(), value(entry.getValue(), objects));
            }
            return objects.apply(map);
        }
        if (node.isArray()) {
            List<@Nullable Object> list = new ArrayList<>(node.size());
            for (JsonNode element : node.values()) {
                list.add(value(element, objects));
            }
            return list;
        }
        if (node.isString()) {
            return node.getStringValue();
        }
        if (node.isBoolean()) {
            return node.getBooleanValue();
        }
        if (node.isNumber()) {
            return number(node.getNumberValue());
        }
        return null;
    }

    private static Number number(Number number) {
        if (number instanceof Integer || number instanceof Long || number instanceof Short || number instanceof Byte) {
            return number.longValue();
        }
        if (number instanceof BigInteger integer) {
            return integer.bitLength() < Long.SIZE ? (Number) integer.longValue() : integer;
        }
        return number.doubleValue();
    }
}
