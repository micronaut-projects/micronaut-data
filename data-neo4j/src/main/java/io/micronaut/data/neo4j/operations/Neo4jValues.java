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
package io.micronaut.data.neo4j.operations;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.graph.runtime.GraphEdge;
import io.micronaut.data.graph.runtime.GraphNode;
import io.micronaut.data.graph.runtime.GraphPathValue;
import io.micronaut.data.graph.runtime.GraphRecord;
import org.jspecify.annotations.Nullable;
import org.neo4j.driver.Record;
import org.neo4j.driver.Value;
import org.neo4j.driver.summary.SummaryCounters;
import org.neo4j.driver.types.IsoDuration;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Path;
import org.neo4j.driver.types.Relationship;

import java.time.Duration;
import java.time.Period;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decodes values returned by the Neo4j driver into driver independent graph values.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class Neo4jValues {

    private Neo4jValues() {
    }

    static GraphRecord decode(Record record) {
        List<Object> values = new ArrayList<>(record.size());
        for (Value value : record.values()) {
            values.add(decode(value));
        }
        return new GraphRecord(record.keys(), values);
    }

    static @Nullable Object decode(@Nullable Value value) {
        if (value == null || value.isNull()) {
            return null;
        }
        return decodeObject(value.asObject());
    }

    private static @Nullable Object decodeObject(@Nullable Object value) {
        if (value instanceof Node node) {
            return node(node);
        }
        if (value instanceof Relationship relationship) {
            return relationship(relationship);
        }
        if (value instanceof Path path) {
            List<GraphNode> nodes = new ArrayList<>();
            for (Node node : path.nodes()) {
                nodes.add(node(node));
            }
            List<GraphEdge> relationships = new ArrayList<>();
            for (Relationship relationship : path.relationships()) {
                relationships.add(relationship(relationship));
            }
            return new GraphPathValue(nodes, relationships);
        }
        if (value instanceof List<?> list) {
            List<Object> decoded = new ArrayList<>(list.size());
            for (Object item : list) {
                decoded.add(decodeObject(item));
            }
            return decoded;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> decoded = new LinkedHashMap<>();
            map.forEach((k, v) -> decoded.put(String.valueOf(k), decodeObject(v)));
            return decoded;
        }
        if (value instanceof IsoDuration duration) {
            return duration(duration);
        }
        return value;
    }

    /**
     * Adapts a Neo4j duration to the Java type that represents it exactly: a {@link Duration} when it only has
     * seconds and nanoseconds, a {@link Period} when it only has months and days. A duration with both, such as
     * {@code P1DT2H}, has no exact Java counterpart because a day is not a fixed number of seconds. It stays a driver
     * value: a node can hold one that the entity does not declare, so it is only rejected when it is read into a
     * {@link Duration} or a {@link Period}, by {@link Neo4jDurationConverters}. So does a calendar duration too long
     * for a {@link Period}.
     *
     * <p>Neo4j keeps the months of a duration without its years, so a {@link Period} is read back normalized:
     * {@code P1Y} and {@code P12M} are both read as {@code P1Y}. A zero duration is read as {@link Duration#ZERO},
     * which {@link Neo4jDurationConverters} reads into a {@link Period} as {@link Period#ZERO}.</p>
     */
    private static Object duration(IsoDuration duration) {
        boolean calendar = duration.months() != 0 || duration.days() != 0;
        boolean time = duration.seconds() != 0 || duration.nanoseconds() != 0;
        if (calendar && time) {
            return duration;
        }
        if (calendar) {
            long years = duration.months() / 12;
            long days = duration.days();
            if (years != (int) years || days != (int) days) {
                return duration;
            }
            return Period.of((int) years, (int) (duration.months() % 12), (int) days);
        }
        return Duration.ofSeconds(duration.seconds(), duration.nanoseconds());
    }

    /**
     * @param counters The counters of a query
     * @return The number of nodes, relationships, properties and labels the query changed
     */
    static long updateCount(SummaryCounters counters) {
        return (long) counters.nodesCreated() + counters.nodesDeleted() + counters.relationshipsCreated()
            + counters.relationshipsDeleted() + counters.propertiesSet() + counters.labelsAdded() + counters.labelsRemoved();
    }

    // Numeric identifiers are matched with id(n), and the driver's id() is the same value
    @SuppressWarnings("deprecation")
    private static GraphNode node(Node node) {
        List<String> labels = new ArrayList<>();
        node.labels().forEach(labels::add);
        return new GraphNode(node.elementId(), labels, node.asMap(Neo4jValues::decode), node.id());
    }

    @SuppressWarnings("deprecation")
    private static GraphEdge relationship(Relationship relationship) {
        return new GraphEdge(relationship.elementId(), relationship.type(), relationship.startNodeElementId(),
            relationship.endNodeElementId(), relationship.asMap(Neo4jValues::decode), relationship.id());
    }
}
