/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.search.opensearch.transport;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.BulkResponses;
import io.micronaut.data.search.document.runtime.SearchTransport;
import org.jspecify.annotations.Nullable;
import jakarta.json.JsonNumber;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.stream.JsonParser;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.json.JsonpMapper;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch._types.Script;
import org.opensearch.client.opensearch._types.VersionType;
import org.opensearch.client.opensearch.core.DeleteByQueryResponse;
import org.opensearch.client.opensearch.core.DeleteRequest;
import org.opensearch.client.opensearch.core.IndexRequest;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.bulk.BulkOperation;
import org.opensearch.client.opensearch.core.bulk.BulkResponseItem;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.search.Hit;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionException;

/**
 * Translates the JSON request bodies of the document search store into OpenSearch client requests,
 * shared by the blocking and the async transport.
 */
@Internal
final class OpenSearchRequests {

    /**
     * The index settings enabling the k-NN plugin, in nested form so declared {@code index} settings merge with them.
     */
    static final Map<String, Object> KNN_SETTINGS = Map.of("index", Map.of("knn", true));

    private static final String STORE = "OpenSearch";
    private static final String QUERY = "query";
    private static final String SORT = "sort";
    private static final String HIGHLIGHT = "highlight";
    private static final String FILTER = "filter";

    private OpenSearchRequests() {
    }

    /**
     * The typed request of a search body. The body is read by the client's own request deserializer, so every key the
     * OpenSearch search API knows is forwarded, such as {@code _source}, {@code aggs}, {@code post_filter} or a
     * {@code track_total_hits} of {@code false} or a number; a key it does not know fails the request. The parts the
     * query builder renders in the Elasticsearch form are rewritten first: the {@code knn} clauses, the list of
     * highlighted fields, and a single {@code sort} entry, which becomes a list. A {@code null} sort value of
     * {@code search_after}, the value of a document without the field, stays a JSON null.
     *
     * @param mapper The client's mapper
     * @param index The index
     * @param body The body
     * @return The request
     */
    static SearchRequest searchRequest(JsonpMapper mapper, String index, String body) {
        Map<String, Object> parsed = parse(mapper, body);
        Object query = parsed.get(QUERY);
        if (query != null) {
            parsed.put(QUERY, translateKnn(query));
        }
        Object sort = parsed.get(SORT);
        if (sort != null && !(sort instanceof List<?>)) {
            parsed.put(SORT, List.of(sort));
        }
        Object highlight = parsed.get(HIGHLIGHT);
        if (highlight != null) {
            parsed.put(HIGHLIGHT, highlightWithFieldMap(highlight));
        }
        SearchRequest request;
        try {
            request = JsonData.of(parsed, mapper).to(SearchRequest.class, mapper);
        } catch (RuntimeException e) {
            throw new DataAccessException("The request body is not a valid OpenSearch search request: " + e.getMessage(), e);
        }
        rejectDroppedKeys(mapper, parsed, request);
        return request.toBuilder().index(index).build();
    }

    /**
     * Fails on a key of the body that the client's request does not hold: its deserializer skips the keys it does
     * not know, which would otherwise run the search without them.
     */
    private static void rejectDroppedKeys(JsonpMapper mapper, Map<String, Object> body, SearchRequest request) {
        java.io.StringWriter json = new java.io.StringWriter();
        try (jakarta.json.stream.JsonGenerator generator = mapper.jsonProvider().createGenerator(json)) {
            request.serialize(generator, mapper);
        }
        java.util.Set<String> sent = parse(mapper, json.toString()).keySet();
        for (String key : body.keySet()) {
            boolean alias = "aggs".equals(key) && sent.contains("aggregations");
            if (!sent.contains(key) && !alias) {
                throw new DataAccessException("The request body is not a valid OpenSearch search request: the key '" + key
                    + "' is not part of the OpenSearch search API");
            }
        }
    }

    static FieldValue fieldValue(@Nullable Object value) {
        if (value == null) {
            // the sort value of a document without the field, which search_after must send back as null
            return FieldValue.NULL;
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return FieldValue.of(((Number) value).longValue());
        }
        if (value instanceof Number number) {
            return FieldValue.of(number.doubleValue());
        }
        if (value instanceof Boolean bool) {
            return FieldValue.of(bool);
        }
        return FieldValue.of(String.valueOf(value));
    }

    /**
     * The source of a document the store found, empty when the store returned none, as for an index whose
     * mapping disables {@code _source}; a source the document has is copied as the store returned it.
     *
     * @param source The source of the response
     * @return The document
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> source(@Nullable Map<?, ?> source) {
        return source == null ? Map.of() : (Map<String, Object>) source;
    }

    static List<Object> sortValues(List<FieldValue> sort) {
        if (sort == null || sort.isEmpty()) {
            return List.of();
        }
        List<Object> values = new ArrayList<>(sort.size());
        for (FieldValue value : sort) {
            values.add(value._get());
        }
        return values;
    }

    static <T> IndexRequest.Builder<T> indexRequest(IndexRequest.Builder<T> builder, String index, @Nullable String id, T source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        builder.index(index).id(id).document(source).refresh(refresh(refresh));
        if (version != null) {
            builder.version(version).versionType(VersionType.External);
        }
        return builder;
    }

    /**
     * A delete checked against the version the entity was read at: {@code external_gte} accepts that
     * version and rejects the delete when the stored document is newer.
     */
    static DeleteRequest.Builder deleteRequest(DeleteRequest.Builder builder, String index, String id, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        builder.index(index).id(id).refresh(refresh(refresh));
        if (version != null) {
            builder.version(version).versionType(VersionType.ExternalGte);
        }
        return builder;
    }

    /**
     * Maps a version conflict (HTTP 409) to {@link OptimisticLockException} and the other errors of the
     * store and the I/O failures to {@link DataAccessException}; other runtime failures pass through.
     */
    static RuntimeException conflictOrFailure(Throwable error, @Nullable String id) {
        return conflictOrFailure(error, id, "request");
    }

    /**
     * Maps a version conflict (HTTP 409) to {@link OptimisticLockException} and the other errors of the
     * store and the I/O failures to {@link DataAccessException} naming the operation; other runtime
     * failures pass through. The status is read like {@link OpenSearchAsyncSearchTransport#status(Throwable)},
     * as the async client reports a store response as the exception of its HTTP transport.
     */
    static RuntimeException conflictOrFailure(Throwable error, @Nullable String id, String operation) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (OpenSearchAsyncSearchTransport.status(cause) == 409) {
            String reason = cause instanceof OpenSearchException openSearchException ? openSearchException.error().reason() : cause.getMessage();
            return new OptimisticLockException("Document " + id + " was modified concurrently: " + reason, cause);
        }
        if (cause instanceof RuntimeException runtime && !(cause instanceof OpenSearchException)) {
            return runtime;
        }
        return new DataAccessException("OpenSearch " + operation + " failed: " + cause.getMessage(), cause);
    }

    static SearchTransport.SearchHits toHits(SearchResponse<Map> response) {
        List<SearchTransport.SearchHit> hits = new ArrayList<>(response.hits().hits().size());
        for (Hit<Map> hit : response.hits().hits()) {
            hits.add(new SearchTransport.SearchHit(hit.id(), hit.score(), hit.source() == null ? Map.of() : (Map<String, Object>) hit.source(),
                hit.highlight(), hit.version(), sortValues(hit.sort())));
        }
        long total = response.hits().total() == null ? hits.size() : response.hits().total().value();
        Float maxScore = response.hits().maxScore();
        return new SearchTransport.SearchHits(hits, total, maxScore == null ? null : maxScore.doubleValue());
    }

    static BulkRequest bulkRequest(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<BulkOperation> operations = new ArrayList<>(documents.size());
        for (SearchTransport.BulkDocument document : documents) {
            Long version = document.version();
            if (document.create()) {
                operations.add(BulkOperation.of(op -> op.create(c -> c.id(document.id()).document(document.source()))));
            } else if (version == null) {
                operations.add(BulkOperation.of(op -> op.index(i -> i.id(document.id()).document(document.source()))));
            } else {
                operations.add(BulkOperation.of(op -> op.index(i -> i.id(document.id()).document(document.source())
                    .version(version).versionType(VersionType.External))));
            }
        }
        return BulkRequest.of(b -> b.index(index).operations(operations).refresh(refresh(refresh)));
    }

    static List<String> bulkIds(BulkResponse response) {
        return BulkResponses.ids(STORE, response.items(), OpenSearchRequests::errorReason, BulkResponseItem::id, BulkResponseItem::status);
    }

    /**
     * The bulk request of an update: a versioned document is indexed with its external version; an unversioned one
     * is an update whose script replaces the whole source, so the store rejects it when it holds no such document
     * rather than creating one, as an index request would.
     */
    static BulkRequest bulkUpdateRequest(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return bulkUpdateRequest(index, documents, null, refresh);
    }

    static BulkRequest bulkUpdateRequest(String index, List<SearchTransport.BulkDocument> documents,
                                         @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        List<BulkOperation> operations = new ArrayList<>(documents.size());
        for (SearchTransport.BulkDocument document : documents) {
            Long version = document.version();
            if (version != null && versionField != null) {
                operations.add(BulkOperation.of(op -> op.update(u -> u.id(document.id()).script(Script.of(s -> s.inline(i -> i
                    .source(SearchTransport.REPLACE_VERSIONED_SOURCE_SCRIPT)
                    .params(Map.of(
                        SearchTransport.REPLACE_SOURCE_PARAMETER, JsonData.of(document.source()),
                        SearchTransport.VERSION_FIELD_PARAMETER, JsonData.of(versionField),
                        SearchTransport.EXPECTED_VERSION_PARAMETER, JsonData.of(version)))))))));
            } else if (version != null) {
                operations.add(BulkOperation.of(op -> op.index(i -> i.id(document.id()).document(document.source())
                    .version(version).versionType(VersionType.External))));
            } else {
                operations.add(BulkOperation.of(op -> op.update(u -> u.id(document.id()).script(Script.of(s -> s.inline(i -> i
                    .source(SearchTransport.REPLACE_SOURCE_SCRIPT)
                    .params(SearchTransport.REPLACE_SOURCE_PARAMETER, JsonData.of(document.source()))))))));
            }
        }
        return BulkRequest.of(b -> b.index(index).operations(operations).refresh(refresh(refresh)));
    }

    /** The bulk request of a delete: each document checked against its version with {@code external_gte}. */
    static BulkRequest bulkDeleteRequest(String index, List<SearchTransport.BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<BulkOperation> operations = new ArrayList<>(documents.size());
        for (SearchTransport.BulkDelete document : documents) {
            operations.add(BulkOperation.of(op -> op.delete(d -> {
                d.id(document.id());
                if (document.version() != null) {
                    d.version(document.version()).versionType(VersionType.ExternalGte);
                }
                return d;
            })));
        }
        return BulkRequest.of(b -> b.index(index).operations(operations).refresh(refresh(refresh)));
    }

    static List<@Nullable String> updatedIds(BulkResponse response) {
        return updatedIds(response, false);
    }

    static List<@Nullable String> updatedIds(BulkResponse response, boolean versioned) {
        return BulkResponses.updatedIds(STORE, response.items(), OpenSearchRequests::errorReason, BulkResponseItem::id, BulkResponseItem::status, BulkResponseItem::result, versioned);
    }

    static List<Boolean> deleted(BulkResponse response) {
        return BulkResponses.deleted(STORE, response.items(), OpenSearchRequests::errorReason, BulkResponseItem::id, BulkResponseItem::status);
    }

    @Nullable
    private static String errorReason(BulkResponseItem item) {
        return item.error() == null ? null : item.error().reason();
    }

    /**
     * The documents a delete by query removed. The request stops at its first version conflict or other failure and
     * leaves the documents it has not reached, so a response with failures is an error rather than a smaller count.
     *
     * @param response The response
     * @return The number of deleted documents
     */
    static long deletedByQuery(DeleteByQueryResponse response) {
        if (!response.failures().isEmpty()) {
            long conflicts = response.versionConflicts() == null ? 0 : response.versionConflicts();
            throw new DataAccessException(STORE + " delete by query failed on " + response.failures().size() + " documents ("
                + conflicts + " version conflicts) after deleting " + (response.deleted() == null ? 0 : response.deleted())
                + ": " + response.failures().get(0).cause().reason());
        }
        return response.deleted() == null ? 0L : response.deleted();
    }

    static Map<String, Object> parse(JsonpMapper mapper, String body) {
        try (JsonParser parser = mapper.jsonProvider().createParser(new StringReader(body))) {
            return (Map<String, Object>) Objects.requireNonNull(plain(JsonData.from(parser, mapper).to(Map.class, mapper)));
        }
    }

    /**
     * Turns the JSON-P values the mapper leaves in a parsed body into plain Java values, so the
     * rewritten clauses serialize as JSON again instead of as beans.
     *
     * @param value The parsed value
     * @return The plain value
     */
    @Nullable
    static Object plain(@Nullable Object value) {
        if (value instanceof JsonValue json) {
            return switch (json.getValueType()) {
                case OBJECT -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    json.asJsonObject().forEach((key, member) -> map.put(key, plain(member)));
                    yield map;
                }
                case ARRAY -> {
                    List<Object> list = new ArrayList<>();
                    for (JsonValue item : json.asJsonArray()) {
                        list.add(plain(item));
                    }
                    yield list;
                }
                case STRING -> ((JsonString) json).getString();
                case NUMBER -> {
                    JsonNumber number = (JsonNumber) json;
                    yield number.isIntegral() ? (Object) number.longValue() : (Object) number.doubleValue();
                }
                case TRUE -> Boolean.TRUE;
                case FALSE -> Boolean.FALSE;
                case NULL -> null;
            };
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, member) -> copy.put(String.valueOf(key), plain(member)));
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(plain(item));
            }
            return copy;
        }
        return value;
    }

    static Query query(JsonpMapper mapper, Map<String, Object> body) {
        Object query = body.get(QUERY);
        if (query == null) {
            return Query.of(q -> q.matchAll(m -> m));
        }
        return JsonData.of(translateKnn(query), mapper).to(Query.class, mapper);
    }

    /**
     * @param dimensions The vector dimension
     * @return The {@code knn_vector} mapping with the Lucene HNSW engine and cosine similarity
     * @throws IllegalStateException Without a dimension, which OpenSearch requires, so the index creation fails
     * rather than the first vector query
     */
    static Map<String, Object> knnVectorMapping(int dimensions) {
        if (dimensions <= 0) {
            throw new IllegalStateException("An OpenSearch knn_vector field needs a dimension: declare it with @Column(length = n) on the Vector property");
        }
        Map<String, Object> mapping = new LinkedHashMap<>();
        mapping.put("type", "knn_vector");
        mapping.put("dimension", dimensions);
        mapping.put("method", Map.of("name", "hnsw", "space_type", "cosinesimil", "engine", "lucene"));
        return mapping;
    }

    /**
     * The OpenSearch form of an Elasticsearch knn clause: the vector with k, or a radial search by distance,
     * and the filter the nearest neighbours are searched among.
     */
    private static Map<String, Object> knnClause(Map<?, ?> knn) {
        Map<String, Object> clause = new LinkedHashMap<>();
        clause.put("vector", knn.get("query_vector"));
        if (knn.get("similarity") instanceof Number number) {
            // a radial search takes exactly one of k, max_distance and min_score
            clause.put("max_distance", 1d - number.doubleValue());
        } else {
            clause.put("k", knn.get("k"));
        }
        if (knn.get(FILTER) != null) {
            clause.put(FILTER, translateKnn(knn.get(FILTER)));
        }
        return clause;
    }

    /**
     * Rewrites the Elasticsearch-shaped {@code knn} clauses the query builder renders into the OpenSearch
     * {@code knn} query: {@code {"knn": {"<field>": {"vector": [...], "k": n, "max_distance": d}}}}.
     *
     * @param node A query node
     * @return The node with its knn clauses rewritten
     */
    static Object translateKnn(Object node) {
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object value = entry.getValue();
                if ("knn".equals(key) && value instanceof Map<?, ?> knn && knn.containsKey("field")) {
                    copy.put("knn", Map.of(String.valueOf(knn.get("field")), knnClause(knn)));
                } else {
                    copy.put(key, translateKnn(value));
                }
            }
            return copy;
        }
        if (node instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(translateKnn(item));
            }
            return copy;
        }
        return node;
    }

    /**
     * The query builder lists the highlighted fields as one object per field; the OpenSearch client
     * only reads them as a map. The clause options, such as {@code number_of_fragments}, are parsed as
     * JSON-P numbers, which the client's mapper would write as objects, so they become Java numbers.
     *
     * @param highlight The parsed highlight clause
     * @return The clause with the fields as a map
     */
    @SuppressWarnings("unchecked")
    static Object highlightWithFieldMap(Object highlight) {
        if (highlight instanceof Map<?, ?> clause && clause.get("fields") instanceof List<?> fields) {
            Map<String, Object> merged = new LinkedHashMap<>();
            for (Object field : fields) {
                if (field instanceof Map<?, ?> entry) {
                    merged.putAll((Map<String, Object>) entry);
                }
            }
            Map<String, Object> rewritten = new LinkedHashMap<>();
            for (Map.Entry<String, Object> option : ((Map<String, Object>) clause).entrySet()) {
                rewritten.put(option.getKey(), option.getValue() instanceof JsonNumber number ? plainNumber(number) : option.getValue());
            }
            rewritten.put("fields", merged);
            return rewritten;
        }
        return highlight;
    }

    private static Number plainNumber(JsonNumber number) {
        return number.isIntegral() ? number.longValue() : number.doubleValue();
    }

    /**
     * Reads a scalar of a parsed body, which the JSON-P mapper leaves as a JSON value.
     *
     * @param mapper The mapper
     * @param value The parsed value
     * @param type The scalar type
     * @param <T> The scalar type
     * @return The value, or {@code null} when absent
     */
    @Nullable
    static <T> T scalar(JsonpMapper mapper, @Nullable Object value, Class<T> type) {
        if (value == null) {
            return null;
        }
        if (type.isInstance(value)) {
            return type.cast(value);
        }
        if (value instanceof Number number && type == Integer.class) {
            return type.cast(number.intValue());
        }
        if (value instanceof Number number && type == Double.class) {
            return type.cast(number.doubleValue());
        }
        return JsonData.of(value, mapper).to(type, mapper);
    }

    /**
     * @param refresh The configured refresh
     * @return The refresh of a delete_by_query, which only accepts true or false
     */
    static Refresh deleteByQueryRefresh(DocumentSearchConfiguration.Refresh refresh) {
        return refresh == DocumentSearchConfiguration.Refresh.NONE ? Refresh.False : Refresh.True;
    }

    static Refresh refresh(DocumentSearchConfiguration.Refresh refresh) {
        return switch (refresh) {
            case NONE -> Refresh.False;
            case WAIT_FOR -> Refresh.WaitFor;
            case TRUE -> Refresh.True;
        };
    }
}
