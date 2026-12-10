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
package io.micronaut.data.graph.runtime.oracle;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.graph.model.query.builder.LiteralMasker;
import io.micronaut.data.graph.model.query.builder.OracleGraphQueryBuilder;
import io.micronaut.data.graph.runtime.GraphEdge;
import io.micronaut.data.graph.runtime.GraphNode;
import io.micronaut.data.graph.runtime.GraphPathValue;
import io.micronaut.data.graph.runtime.GraphJsonValues;
import io.micronaut.data.graph.runtime.GraphRecord;
import io.micronaut.json.JsonMapper;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Turns the rows of Oracle property graph queries into graph records, rebuilding nodes, relationships and paths
 * from columns aliased {@code "<variable>__<property>"}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class OracleGraphRows {

    private static final String SEPARATOR = OracleGraphQueryBuilder.SEPARATOR;
    private static final Logger LOG = LoggerFactory.getLogger(OracleGraphRows.class);
    private static final int MAX_HIDDEN_ATTRIBUTES = 1024;
    /**
     * The schemaless properties hidden by a column, by label, that a warning has been logged for.
     */
    private static final Set<String> HIDDEN_ATTRIBUTES = ConcurrentHashMap.newKeySet();
    private static final Pattern NOT_IN = Pattern.compile("(?i)\\bNOT\\s+IN\\s*\\(\\s*$");
    private static final Pattern IN = Pattern.compile("(?i)\\bIN\\s*\\(\\s*$");
    /**
     * The most expressions Oracle accepts in a list (ORA-01795).
     */
    private static final int MAX_LIST_SIZE = 1000;

    private OracleGraphRows() {
    }

    /**
     * Binds the parameters of a query by position. A {@code ?} takes the next value in order and a {@code $name}
     * takes the value of that name, which is how queries passed to the repository operations write parameters. A
     * parameter that is a collection is expanded into one {@code ?} per element.
     *
     * @param query      The query
     * @param parameters The parameters
     * @return The query and the flattened parameters
     */
    public static Expanded expand(String query, Map<String, @Nullable Object> parameters) {
        String masked = LiteralMasker.mask(query, true);
        StringBuilder sb = new StringBuilder(query.length());
        List<Object> flattened = new ArrayList<>(parameters.size());
        Iterator<@Nullable Object> values = parameters.values().iterator();
        int i = 0;
        while (i < query.length()) {
            char c = masked.charAt(i);
            int nameEnd = c == '$' ? parameterNameEnd(masked, i) : -1;
            if (c == '?') {
                if (!values.hasNext()) {
                    throw new IllegalStateException("The query has more parameters than values: " + query);
                }
                appendParameter(sb, flattened, values.next(), closesList(masked, i + 1));
                i++;
            } else if (nameEnd > 0) {
                String name = masked.substring(i + 1, nameEnd);
                if (!parameters.containsKey(name)) {
                    throw new IllegalStateException("The query has the parameter $" + name + " without a value: " + query);
                }
                appendParameter(sb, flattened, parameters.get(name), closesList(masked, nameEnd));
                i = nameEnd;
            } else {
                sb.append(query.charAt(i));
                i++;
            }
        }
        return new Expanded(sb.toString(), flattened);
    }

    /**
     * @return The offset after the name of the parameter opening at the given offset, or -1 if the dollar is part of a
     *         name such as {@code v$session}
     */
    private static int parameterNameEnd(String query, int dollar) {
        if (dollar > 0 && isNameCharacter(query.charAt(dollar - 1))) {
            return -1;
        }
        int end = dollar + 1;
        while (end < query.length() && isNameCharacter(query.charAt(end))) {
            end++;
        }
        return end > dollar + 1 && !Character.isDigit(query.charAt(dollar + 1)) ? end : -1;
    }

    private static boolean isNameCharacter(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /**
     * Whether a parameter is the last item of a list: the next character that is not a space closes it.
     */
    private static boolean closesList(String masked, int from) {
        int i = from;
        while (i < masked.length() && Character.isWhitespace(masked.charAt(i))) {
            i++;
        }
        return i < masked.length() && masked.charAt(i) == ')';
    }

    private static void appendParameter(StringBuilder sb, List<Object> flattened, @Nullable Object value, boolean closesList) {
        if (!(value instanceof Collection<?> collection)) {
            sb.append('?');
            flattened.add(value);
        } else if (collection.isEmpty()) {
            appendEmpty(sb, closesList);
        } else if (collection.size() > MAX_LIST_SIZE) {
            throw new IllegalArgumentException("A collection of " + collection.size() + " values cannot be bound to an Oracle property graph query: "
                + "Oracle accepts at most " + MAX_LIST_SIZE + " expressions in a list (ORA-01795)");
        } else {
            for (int j = 0; j < collection.size(); j++) {
                sb.append(j == 0 ? "?" : ", ?");
            }
            flattened.addAll(collection);
        }
    }

    /**
     * An empty collection is a list with nothing in it. {@code x IN (NULL)} is unknown rather than false, so the
     * NOT of a compiled {@code NOT (x IN (?))} would drop every row: the sole item of an IN list is closed with a
     * false condition, which makes the test false and its negation true.
     */
    private static void appendEmpty(StringBuilder sb, boolean closesList) {
        if (NOT_IN.matcher(sb).find()) {
            // NOT IN (NULL) is never true, where a NOT IN of nothing should match every row; the expression before
            // NOT IN is not known here, so it cannot be rewritten
            throw new IllegalArgumentException("An empty collection cannot be bound to NOT IN on Oracle property graphs, write NOT (x IN (...)) instead: " + sb);
        }
        sb.append("NULL");
        if (closesList && IN.matcher(sb.substring(0, sb.length() - "NULL".length())).find()) {
            sb.append(") AND (1 = 0");
        }
    }

    /**
     * Whether a column holds the schemaless properties of a node, which drivers read as JSON text.
     *
     * @param column The column label
     * @return Whether to read the column as a string
     */
    public static boolean isJsonText(String column) {
        return column.endsWith(SEPARATOR + OracleGraphQueryBuilder.DYNAMIC_ATTRIBUTES_COLUMN);
    }

    /**
     * Decodes the rows of a query.
     *
     * @param jsonMapper Reads the JSON of schemaless properties
     * @param columns    The column names
     * @param rows       The rows
     * @return The records
     */
    public static List<GraphRecord> decode(JsonMapper jsonMapper, List<String> columns, List<List<@Nullable Object>> rows) {
        if (columns.contains(OracleGraphQueryBuilder.PATH_MATCH_COLUMN)) {
            return decodePaths(jsonMapper, columns, rows);
        }
        List<GraphRecord> records = new ArrayList<>(rows.size());
        for (int r = 0; r < rows.size(); r++) {
            records.add(decodeRow(jsonMapper, columns, rows.get(r), r));
        }
        return records;
    }

    public static GraphRecord decodeRow(JsonMapper jsonMapper, List<String> columns, List<@Nullable Object> row, int rowIndex) {
        Map<String, Map<String, @Nullable Object>> groups = group(columns, row);
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        Map<String, GraphNode> nodes = nodes(jsonMapper, groups, rowIndex);
        for (Map.Entry<String, Map<String, @Nullable Object>> group : groups.entrySet()) {
            String prefix = group.getKey();
            Map<String, @Nullable Object> fields = group.getValue();
            if (prefix.isEmpty()) {
                fields.forEach((column, value) -> {
                    keys.add(column);
                    values.add(value);
                });
            } else if (nodes.containsKey(prefix)) {
                keys.add(switch (prefix) {
                    case "s" -> "f";
                    default -> prefix;
                });
                values.add(nodes.get(prefix));
            } else if (fields.containsKey(OracleGraphQueryBuilder.TYPE_COLUMN)) {
                keys.add(prefix);
                values.add(edge(fields, nodes, rowIndex));
            }
        }
        return new GraphRecord(keys, values);
    }

    private static Map<String, GraphNode> nodes(JsonMapper jsonMapper, Map<String, Map<String, @Nullable Object>> groups, int rowIndex) {
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, @Nullable Object>> group : groups.entrySet()) {
            Map<String, @Nullable Object> fields = group.getValue();
            if (!fields.containsKey(OracleGraphQueryBuilder.TYPE_COLUMN)
                && (fields.containsKey(OracleGraphQueryBuilder.ID_COLUMN) || fields.containsKey(OracleGraphQueryBuilder.LABEL_COLUMN))) {
                nodes.put(group.getKey(), node(jsonMapper, fields, rowIndex));
            }
        }
        for (Map<String, @Nullable Object> fields : groups.values()) {
            GraphNode start = nodes.get("s");
            GraphNode end = nodes.get("t");
            if (fields.get(OracleGraphQueryBuilder.FORWARD_COLUMN) instanceof Number forward && forward.intValue() == 0
                && start != null && end != null) {
                // An undirected edge matched from its destination: s and t stand for the source and destination below
                nodes.put("s", end);
                nodes.put("t", start);
            }
        }
        return nodes;
    }

    private static GraphEdge edge(Map<String, @Nullable Object> fields, Map<String, GraphNode> nodes, int rowIndex) {
        GraphNode from = nodes.get("s");
        GraphNode to = nodes.get("t");
        Object id = fields.get(OracleGraphQueryBuilder.ID_COLUMN);
        return new GraphEdge(id == null ? rowIndex : id, String.valueOf(fields.get(OracleGraphQueryBuilder.TYPE_COLUMN)),
            from == null ? rowIndex : from.id(), to == null ? rowIndex : to.id(), edgeProperties(fields));
    }

    private static Map<String, Object> edgeProperties(Map<String, @Nullable Object> fields) {
        Map<String, Object> properties = new LinkedHashMap<>(fields);
        properties.remove(OracleGraphQueryBuilder.ID_COLUMN);
        properties.remove(OracleGraphQueryBuilder.TYPE_COLUMN);
        properties.remove(OracleGraphQueryBuilder.FORWARD_COLUMN);
        // A relationship has no null properties in Cypher, and GraphRelationship does not accept them
        properties.values().removeIf(Objects::isNull);
        return properties;
    }

    /**
     * The edge of a step, in its stored direction. An edge without an identifier column is given a synthetic one.
     */
    private static GraphEdge pathEdge(Map<String, @Nullable Object> fields, GraphNode start, GraphNode end, String syntheticId) {
        Object type = fields.get(OracleGraphQueryBuilder.TYPE_COLUMN);
        Object id = fields.get(OracleGraphQueryBuilder.ID_COLUMN);
        boolean reversed = fields.get(OracleGraphQueryBuilder.FORWARD_COLUMN) instanceof Number forward && forward.intValue() == 0;
        return new GraphEdge(id == null ? syntheticId : id, type == null ? "" : type.toString(),
            reversed ? end.id() : start.id(), reversed ? start.id() : end.id(), edgeProperties(fields));
    }

    public static List<GraphRecord> decodePaths(JsonMapper jsonMapper, List<String> columns, List<List<@Nullable Object>> rows) {
        Map<Object, List<Map<String, Map<String, @Nullable Object>>>> paths = new LinkedHashMap<>();
        for (List<@Nullable Object> row : rows) {
            Map<String, Map<String, @Nullable Object>> groups = group(columns, row);
            Object match = groups.getOrDefault("p", Map.of()).get("M_");
            paths.computeIfAbsent(match == null ? paths.size() : match, k -> new ArrayList<>()).add(groups);
        }
        List<GraphPathValue> values = new ArrayList<>(paths.size());
        int[] nextId = {0};
        for (Map.Entry<Object, List<Map<String, Map<String, @Nullable Object>>>> path : paths.entrySet()) {
            values.add(pathValue(jsonMapper, path.getKey(), path.getValue(), nextId));
        }
        // Shortest first, as Cypher orders the paths by their length; a stable sort keeps the order of the matches
        values.sort(Comparator.comparingInt(value -> value.relationships().size()));
        List<GraphRecord> records = new ArrayList<>(values.size());
        for (GraphPathValue value : values) {
            records.add(new GraphRecord(List.of("p"), List.of(value)));
        }
        return records;
    }

    private static GraphPathValue pathValue(JsonMapper jsonMapper, Object key, List<Map<String, Map<String, @Nullable Object>>> steps, int[] nextId) {
        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();
        // The vertices of the path without an identifier column, told apart by their label and properties
        Map<Map<String, @Nullable Object>, Integer> anonymous = new LinkedHashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            Map<String, Map<String, @Nullable Object>> step = steps.get(i);
            // Each step starts where the previous one ended
            GraphNode start = i == 0
                ? pathNode(jsonMapper, step.getOrDefault(OracleGraphQueryBuilder.STEP_START, Map.of()), anonymous, nextId)
                : nodes.get(nodes.size() - 1);
            GraphNode end = pathNode(jsonMapper, step.getOrDefault(OracleGraphQueryBuilder.STEP_END, Map.of()), anonymous, nextId);
            if (i == 0) {
                nodes.add(start);
            }
            edges.add(pathEdge(step.getOrDefault("x", Map.of()), start, end, key + "/" + i));
            nodes.add(end);
        }
        return new GraphPathValue(nodes, edges);
    }

    /**
     * A vertex of a path. A vertex without an identifier column, or whose identifier is null, is given a synthetic
     * identifier: the same one when it appears again in the path with the same label and properties, so that a
     * cycle closes on one node while the other vertices stay distinct.
     */
    private static GraphNode pathNode(JsonMapper jsonMapper, Map<String, @Nullable Object> fields, Map<Map<String, @Nullable Object>, Integer> anonymous, int[] nextId) {
        if (fields.get(OracleGraphQueryBuilder.ID_COLUMN) != null) {
            return node(jsonMapper, fields, 0);
        }
        return node(jsonMapper, fields, anonymous.computeIfAbsent(fields, key -> nextId[0]++));
    }

    private static GraphNode node(JsonMapper jsonMapper, Map<String, @Nullable Object> fields, int rowIndex) {
        Object id = fields.get(OracleGraphQueryBuilder.ID_COLUMN);
        Object label = fields.get(OracleGraphQueryBuilder.LABEL_COLUMN);
        Map<String, Object> properties = new LinkedHashMap<>();
        fields.forEach((name, value) -> {
            if (!name.equals(OracleGraphQueryBuilder.ID_COLUMN) && !name.equals(OracleGraphQueryBuilder.LABEL_COLUMN)
                && !name.equals(OracleGraphQueryBuilder.DYNAMIC_ATTRIBUTES_COLUMN)) {
                properties.put(name, value);
            }
        });
        dynamicAttributes(jsonMapper, fields.get(OracleGraphQueryBuilder.DYNAMIC_ATTRIBUTES_COLUMN)).forEach((name, value) -> {
            if (!properties.containsKey(name)) {
                properties.put(name, value);
            } else if (HIDDEN_ATTRIBUTES.size() < MAX_HIDDEN_ATTRIBUTES
                && HIDDEN_ATTRIBUTES.add(label + "." + name) && LOG.isWarnEnabled()) {
                // Writes reject such a key, so it was written another way, or the column was added later: the
                // declared column wins, also when it is null
                LOG.warn("Schemaless property [{}] of a [{}] vertex has the name of a column and is ignored", name, label);
            }
        });
        return new GraphNode(id == null ? rowIndex : id, label == null ? List.of() : List.of(label.toString()), properties);
    }

    /**
     * Reads the JSON object of the schemaless properties of a node. The driver returns the JSON column as text or as
     * an {@code oracle.sql.json.OracleJsonObject}, whose string form is its JSON text.
     */
    private static Map<String, Object> dynamicAttributes(JsonMapper jsonMapper, @Nullable Object json) {
        if (json == null) {
            return Map.of();
        }
        String text = json instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : json.toString();
        int length = text.length();
        if (GraphJsonValues.read(jsonMapper, text) instanceof Map<?, ?> map) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            map.forEach((key, value) -> {
                // A property set to null was removed
                if (value != null) {
                    attributes.put(key.toString(), value);
                }
            });
            return attributes;
        }
        // The column holds row data, which may be personal, so only its length is reported
        throw new IllegalStateException("Expected a JSON object of schemaless properties, found a value of " + length + " characters");
    }

    private static Map<String, Map<String, @Nullable Object>> group(List<String> columns, List<@Nullable Object> row) {
        Map<String, Map<String, @Nullable Object>> groups = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            String column = columns.get(i);
            int separator = column.indexOf(SEPARATOR);
            String prefix = separator > 0 ? column.substring(0, separator) : "";
            String name = separator > 0 ? column.substring(separator + SEPARATOR.length()) : column;
            groups.computeIfAbsent(prefix, k -> new LinkedHashMap<>()).put(name, row.get(i));
        }
        return groups;
    }

    /**
     * A query whose collection parameters were expanded.
     *
     * @param query      The query
     * @param parameters The parameters
     */
    public record Expanded(String query, List<@Nullable Object> parameters) {
    }
}
