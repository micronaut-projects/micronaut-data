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
package io.micronaut.data.search.elasticsearch.transport;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.OpType;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch._types.VersionType;
import co.elastic.clients.elasticsearch.core.IndexRequest;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.DeleteByQueryResponse;
import co.elastic.clients.elasticsearch.core.DeleteRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkOperation;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import co.elastic.clients.transport.TransportException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.AsyncSearchTransport;
import io.micronaut.data.search.document.runtime.BulkResponses;
import io.micronaut.data.search.document.runtime.SearchTransport;
import org.jspecify.annotations.Nullable;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * The non-blocking {@link AsyncSearchTransport} over the {@link ElasticsearchAsyncClient}, which
 * completes on the HTTP client's threads. It is the {@link SearchTransport#async()} peer of an
 * {@link ElasticsearchSearchTransport}, over the same Elasticsearch transport.
 *
 * @since 5.3.0
 */
@Internal
public final class ElasticsearchAsyncSearchTransport implements AsyncSearchTransport {

    private static final String STORE = "Elasticsearch";
    private static final boolean REST_CLIENT_PRESENT = ClassUtils.isPresent("org.elasticsearch.client.ResponseException", ElasticsearchAsyncSearchTransport.class.getClassLoader());
    // the low-level client of the rest5 transport, a dependency of the Java client that an application on the RestClient may exclude
    private static final boolean REST5_CLIENT_PRESENT = ClassUtils.isPresent("co.elastic.clients.transport.rest5_client.low_level.ResponseException", ElasticsearchAsyncSearchTransport.class.getClassLoader());

    private final ElasticsearchAsyncClient client;

    /**
     * @param client The async client
     */
    public ElasticsearchAsyncSearchTransport(ElasticsearchAsyncClient client) {
        this.client = client;
    }

    @Override
    public CompletionStage<SearchTransport.SearchHits> search(String index, String body) {
        return call(() -> client.search(s -> s.index(index).withJson(new StringReader(body)), Map.class)).thenApply(ElasticsearchAsyncSearchTransport::toHits);
    }

    static SearchTransport.SearchHits toHits(SearchResponse<Map> response) {
        List<SearchTransport.SearchHit> hits = new ArrayList<>(response.hits().hits().size());
        for (Hit<Map> hit : response.hits().hits()) {
            hits.add(new SearchTransport.SearchHit(hit.id(), hit.score(), hit.source() == null ? Map.of() : (Map<String, Object>) hit.source(),
                hit.highlight(), hit.version(), sortValues(hit.sort())));
        }
        long total = response.hits().total() == null ? hits.size() : response.hits().total().value();
        return new SearchTransport.SearchHits(hits, total, response.hits().maxScore());
    }

    @Override
    public CompletionStage<Long> count(String index, String body) {
        return call(() -> client.count(c -> c.index(index).withJson(new StringReader(body)))).thenApply(response -> response.count());
    }

    @Override
    public CompletionStage<String> index(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return index(index, id, source, null, refresh);
    }

    @Override
    public CompletionStage<String> index(String index, @Nullable String id, Map<String, Object> source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        return client.index(i -> indexRequest(i, index, id, source, version, refresh))
            .handle((response, error) -> {
                if (error != null) {
                    throw conflictOrFailure(error, id);
                }
                return response.id();
            });
    }

    static <T> IndexRequest.Builder<T> indexRequest(IndexRequest.Builder<T> builder, String index, @Nullable String id, T source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        builder.index(index).id(id).document(source).refresh(refresh(refresh));
        if (version != null) {
            builder.version(version).versionType(VersionType.External);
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
     * failures pass through. The status is read like {@link #status(Throwable)}, as the async client
     * reports a store response as the exception of its low-level HTTP client.
     */
    static RuntimeException conflictOrFailure(Throwable error, @Nullable String id, String operation) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (status(cause) == 409) {
            String reason = cause instanceof ElasticsearchException elasticsearchException ? elasticsearchException.error().reason() : cause.getMessage();
            return new OptimisticLockException("Document " + id + " was modified concurrently: " + reason, cause);
        }
        if (cause instanceof RuntimeException runtime && !(cause instanceof ElasticsearchException)) {
            return runtime;
        }
        return new DataAccessException("Elasticsearch " + operation + " failed: " + cause.getMessage(), cause);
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

    @Override
    public CompletionStage<Optional<SearchTransport.SearchHit>> getHit(String index, String id) {
        return client.get(g -> g.index(index).id(id), Map.class)
            .thenApply(response -> response.found()
                ? Optional.of(new SearchTransport.SearchHit(id, null, source(response.source()), Map.of(), response.version(), List.of()))
                : Optional.empty());
    }

    @Override
    public CompletionStage<List<String>> bulkIndex(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return client.bulk(bulkRequest(index, documents, refresh)).thenApply(ElasticsearchAsyncSearchTransport::bulkIds);
    }

    static BulkRequest bulkRequest(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<BulkOperation> operations = documents.stream().map(ElasticsearchAsyncSearchTransport::indexOperation).toList();
        return BulkRequest.of(b -> b.index(index).operations(operations).refresh(refresh(refresh)));
    }

    /** One index operation of a bulk request; a versioned document is written with external versioning. */
    private static BulkOperation indexOperation(SearchTransport.BulkDocument document) {
        Long version = document.version();
        if (document.create()) {
            return BulkOperation.of(op -> op.create(c -> c.id(document.id()).document(document.source())));
        }
        if (version == null) {
            return BulkOperation.of(op -> op.index(i -> i.id(document.id()).document(document.source())));
        }
        return BulkOperation.of(op -> op.index(i -> i.id(document.id()).document(document.source()).version(version).versionType(VersionType.External)));
    }

    static List<String> bulkIds(BulkResponse response) {
        return BulkResponses.ids(STORE, response.items(), ElasticsearchAsyncSearchTransport::errorReason, BulkResponseItem::id, BulkResponseItem::status);
    }

    @Override
    public CompletionStage<List<@Nullable String>> bulkUpdate(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return bulkUpdate(index, documents, null, refresh);
    }

    @Override
    public CompletionStage<List<@Nullable String>> bulkUpdate(String index, List<SearchTransport.BulkDocument> documents,
                                                             @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        return client.bulk(bulkUpdateRequest(index, documents, versionField, refresh))
            .thenApply(response -> updatedIds(response, versionField != null));
    }

    @Override
    public CompletionStage<List<Boolean>> bulkDelete(String index, List<SearchTransport.BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        return client.bulk(bulkDeleteRequest(index, documents, refresh)).thenApply(ElasticsearchAsyncSearchTransport::deleted);
    }

    /**
     * The bulk request of an update: an unversioned document uses a source-replacement script so the store
     * rejects missing documents instead of creating them; when {@code versionField} is supplied, a versioned
     * document checks the stored {@code versionField} against the expected version in a script so both stale
     * updates and deleted documents fail without recreating missing documents.
     */
    static BulkRequest bulkUpdateRequest(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return bulkUpdateRequest(index, documents, null, refresh);
    }

    static BulkRequest bulkUpdateRequest(String index, List<SearchTransport.BulkDocument> documents,
                                         @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        List<BulkOperation> operations = documents.stream().map(document -> {
            Long version = document.version();
            if (version != null && versionField != null) {
                return BulkOperation.of(op -> op.update(u -> u.id(document.id()).action(a -> a.script(s -> s
                    .source(source -> source.scriptString(SearchTransport.REPLACE_VERSIONED_SOURCE_SCRIPT))
                    .params(Map.of(
                        SearchTransport.REPLACE_SOURCE_PARAMETER, JsonData.of(document.source()),
                        SearchTransport.VERSION_FIELD_PARAMETER, JsonData.of(versionField),
                        SearchTransport.EXPECTED_VERSION_PARAMETER, JsonData.of(version)))))));
            }
            if (version != null) {
                return indexOperation(document);
            }
            return BulkOperation.of(op -> op.update(u -> u.id(document.id()).action(a -> a.script(s -> s
                .source(source -> source.scriptString(SearchTransport.REPLACE_SOURCE_SCRIPT))
                .params(SearchTransport.REPLACE_SOURCE_PARAMETER, JsonData.of(document.source()))))));
        }).toList();
        return BulkRequest.of(b -> b.index(index).operations(operations).refresh(refresh(refresh)));
    }

    /** The bulk request of a delete: each document checked against its version with {@code external_gte}. */
    static BulkRequest bulkDeleteRequest(String index, List<SearchTransport.BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<BulkOperation> operations = documents.stream().map(document -> BulkOperation.of(op -> op.delete(d -> {
            d.id(document.id());
            if (document.version() != null) {
                d.version(document.version()).versionType(VersionType.ExternalGte);
            }
            return d;
        }))).toList();
        return BulkRequest.of(b -> b.index(index).operations(operations).refresh(refresh(refresh)));
    }

    static List<@Nullable String> updatedIds(BulkResponse response) {
        return updatedIds(response, false);
    }

    static List<@Nullable String> updatedIds(BulkResponse response, boolean versioned) {
        return BulkResponses.updatedIds(STORE, response.items(), ElasticsearchAsyncSearchTransport::errorReason, BulkResponseItem::id, BulkResponseItem::status, BulkResponseItem::result, versioned);
    }

    static List<Boolean> deleted(BulkResponse response) {
        return BulkResponses.deleted(STORE, response.items(), ElasticsearchAsyncSearchTransport::errorReason, BulkResponseItem::id, BulkResponseItem::status);
    }

    @Nullable
    private static String errorReason(BulkResponseItem item) {
        return item.error() == null ? null : item.error().reason();
    }

    @Override
    public CompletionStage<String> create(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return client.index(i -> i.index(index).id(id).opType(OpType.Create).document(source).refresh(refresh(refresh)))
            .handle((response, failure) -> {
                if (failure != null) {
                    throw AsyncSearchTransport.createFailure(index, id, failure, ElasticsearchAsyncSearchTransport::status);
                }
                return response.id();
            });
    }

    /**
     * The HTTP status of a failed request. The async client completes a request the store answered
     * with an error with the exception of the low-level HTTP client rather than an
     * {@link ElasticsearchException}, so both are read.
     *
     * @param failure The failure
     * @return The status, or {@code 0} when the failure is not a store response
     */
    static int status(Throwable failure) {
        if (failure instanceof ElasticsearchException e) {
            return e.status();
        }
        if (failure instanceof TransportException e) {
            return e.statusCode();
        }
        int rest5Status = REST5_CLIENT_PRESENT ? Rest5ClientStatus.status(failure) : 0;
        if (rest5Status > 0) {
            return rest5Status;
        }
        return REST_CLIENT_PRESENT ? RestClientStatus.status(failure) : 0;
    }

    @Override
    public CompletionStage<Optional<Map<String, Object>>> get(String index, String id) {
        return client.get(g -> g.index(index).id(id), Map.class)
            .thenApply(response -> response.found() ? Optional.of(source(response.source())) : Optional.empty());
    }

    @Override
    public CompletionStage<Boolean> delete(String index, String id, DocumentSearchConfiguration.Refresh refresh) {
        return client.delete(d -> d.index(index).id(id).refresh(refresh(refresh))).thenApply(response -> response.result().jsonValue().equals("deleted"));
    }

    @Override
    public CompletionStage<Boolean> delete(String index, String id, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        return client.delete(d -> deleteRequest(d, index, id, version, refresh))
            .handle((response, error) -> {
                if (error != null) {
                    throw conflictOrFailure(error, id);
                }
                return response.result().jsonValue().equals("deleted");
            });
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

    @Override
    public CompletionStage<Long> deleteByQuery(String index, String body, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.deleteByQuery(d -> d.index(index).withJson(new StringReader(body)).refresh(refresh != DocumentSearchConfiguration.Refresh.NONE)))
            .thenApply(ElasticsearchAsyncSearchTransport::deletedByQuery);
    }

    private static <T> CompletionStage<T> call(Supplier<CompletionStage<T>> request) {
        try {
            return request.get();
        } catch (RuntimeException e) {
            return CompletableFuture.failedStage(e);
        }
    }

    /**
     * The documents a delete by query removed. The request stops at its first version conflict or other failure and
     * leaves the documents it has not reached, so a response with failures is an error rather than a smaller count.
     */
    static long deletedByQuery(DeleteByQueryResponse response) {
        if (!response.failures().isEmpty()) {
            long conflicts = response.versionConflicts() == null ? 0 : response.versionConflicts();
            throw new DataAccessException("Elasticsearch delete by query failed on " + response.failures().size() + " documents ("
                + conflicts + " version conflicts) after deleting " + (response.deleted() == null ? 0 : response.deleted())
                + ": " + response.failures().get(0).cause().reason());
        }
        return response.deleted() == null ? 0L : response.deleted();
    }

    static Refresh refresh(DocumentSearchConfiguration.Refresh refresh) {
        return switch (refresh) {
            case NONE -> Refresh.False;
            case WAIT_FOR -> Refresh.WaitFor;
            case TRUE -> Refresh.True;
        };
    }

    /**
     * Reads the low-level {@code RestClient} exception, in its own class so the optional client is
     * loaded only when present.
     */
    private static final class RestClientStatus {

        static int status(Throwable failure) {
            return failure instanceof org.elasticsearch.client.ResponseException e ? e.getResponse().getStatusLine().getStatusCode() : 0;
        }
    }

    /**
     * Reads the exception of the low-level client of the rest5 transport, in its own class so that client is
     * loaded only when present.
     */
    private static final class Rest5ClientStatus {

        static int status(Throwable failure) {
            return failure instanceof co.elastic.clients.transport.rest5_client.low_level.ResponseException e ? e.getResponse().getStatusCode() : 0;
        }
    }
}
