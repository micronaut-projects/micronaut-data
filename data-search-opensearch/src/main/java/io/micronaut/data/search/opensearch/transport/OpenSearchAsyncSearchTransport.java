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
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.AsyncSearchTransport;
import io.micronaut.data.search.document.runtime.SearchTransport;
import org.jspecify.annotations.Nullable;
import org.opensearch.client.json.JsonpMapper;
import org.opensearch.client.opensearch.OpenSearchAsyncClient;
import org.opensearch.client.opensearch._types.OpType;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.transport.OpenSearchTransport;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * The non-blocking {@link AsyncSearchTransport} over an {@link OpenSearchAsyncClient} created from
 * the {@link OpenSearchTransport} of an {@link OpenSearchSearchTransport}, its {@link SearchTransport#async()} peer.
 *
 * @since 5.3.0
 */
@Internal
public final class OpenSearchAsyncSearchTransport implements AsyncSearchTransport {

    private static final boolean HTTP_CLIENT5_PRESENT = ClassUtils.isPresent("org.apache.hc.core5.http.HttpResponse", OpenSearchAsyncSearchTransport.class.getClassLoader());

    private final OpenSearchAsyncClient client;
    private final JsonpMapper mapper;

    /**
     * @param transport The OpenSearch transport
     */
    public OpenSearchAsyncSearchTransport(OpenSearchTransport transport) {
        this(new OpenSearchAsyncClient(transport));
    }

    /**
     * @param client The async client
     */
    public OpenSearchAsyncSearchTransport(OpenSearchAsyncClient client) {
        this.client = client;
        this.mapper = client._transport().jsonpMapper();
    }

    @Override
    public CompletionStage<SearchTransport.SearchHits> search(String index, String body) {
        return call(() -> client.search(OpenSearchRequests.searchRequest(mapper, index, body), Map.class)).thenApply(OpenSearchRequests::toHits);
    }

    @Override
    public CompletionStage<Long> count(String index, String body) {
        return call(() -> {
            Query query = OpenSearchRequests.query(mapper, OpenSearchRequests.parse(mapper, body));
            return client.count(c -> c.index(index).query(query));
        }).thenApply(response -> response.count());
    }

    @Override
    public CompletionStage<String> index(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return index(index, id, source, null, refresh);
    }

    @Override
    public CompletionStage<String> index(String index, @Nullable String id, Map<String, Object> source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.index(i -> OpenSearchRequests.indexRequest(i, index, id, source, version, refresh)))
            .handle((response, error) -> {
                if (error != null) {
                    throw OpenSearchRequests.conflictOrFailure(error, id);
                }
                return response.id();
            });
    }

    @Override
    public CompletionStage<Optional<SearchTransport.SearchHit>> getHit(String index, String id) {
        return call(() -> client.get(g -> g.index(index).id(id), Map.class))
            .thenApply(response -> response.found()
                ? Optional.of(new SearchTransport.SearchHit(id, null, OpenSearchRequests.source(response.source()), Map.of(), response.version(), List.of()))
                : Optional.empty());
    }

    @Override
    public CompletionStage<List<String>> bulkIndex(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.bulk(OpenSearchRequests.bulkRequest(index, documents, refresh))).thenApply(OpenSearchRequests::bulkIds);
    }

    @Override
    public CompletionStage<String> create(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.index(i -> i.index(index).id(id).opType(OpType.Create).document(source).refresh(OpenSearchRequests.refresh(refresh))))
            .handle((response, failure) -> {
                if (failure != null) {
                    throw AsyncSearchTransport.createFailure(index, id, failure, OpenSearchAsyncSearchTransport::status);
                }
                return response.id();
            });
    }

    /**
     * The HTTP status of a failed request. The async client over the Apache HttpClient 5 transport
     * completes a request the store answered with an error with the transport's
     * {@code ResponseException} rather than an {@link OpenSearchException}, so both are read; the HttpClient 5
     * classes are read only when present, as an application on another transport may exclude them.
     *
     * @param failure The failure
     * @return The status, or {@code 0} when the failure is not a store response
     */
    static int status(Throwable failure) {
        if (failure instanceof OpenSearchException e) {
            return e.status();
        }
        return HTTP_CLIENT5_PRESENT ? HttpClient5Status.status(failure) : 0;
    }

    @Override
    public CompletionStage<Optional<Map<String, Object>>> get(String index, String id) {
        return call(() -> client.get(g -> g.index(index).id(id), Map.class))
            .thenApply(response -> response.found() ? Optional.of(OpenSearchRequests.source(response.source())) : Optional.empty());
    }

    @Override
    public CompletionStage<Boolean> delete(String index, String id, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.delete(d -> d.index(index).id(id).refresh(OpenSearchRequests.refresh(refresh)))).thenApply(response -> response.result().jsonValue().equals("deleted"));
    }

    @Override
    public CompletionStage<Boolean> delete(String index, String id, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.delete(d -> OpenSearchRequests.deleteRequest(d, index, id, version, refresh)))
            .handle((response, error) -> {
                if (error != null) {
                    throw OpenSearchRequests.conflictOrFailure(error, id);
                }
                return response.result().jsonValue().equals("deleted");
            });
    }

    @Override
    public CompletionStage<Long> deleteByQuery(String index, String body, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> {
            Query query = OpenSearchRequests.query(mapper, OpenSearchRequests.parse(mapper, body));
            return client.deleteByQuery(d -> d.index(index).query(query).refresh(OpenSearchRequests.deleteByQueryRefresh(refresh)));
        }).thenApply(OpenSearchRequests::deletedByQuery);
    }

    @Override
    public CompletionStage<List<@Nullable String>> bulkUpdate(String index, List<SearchTransport.BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return bulkUpdate(index, documents, null, refresh);
    }

    @Override
    public CompletionStage<List<@Nullable String>> bulkUpdate(String index, List<SearchTransport.BulkDocument> documents,
                                                             @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.bulk(OpenSearchRequests.bulkUpdateRequest(index, documents, versionField, refresh)))
            .thenApply(response -> OpenSearchRequests.updatedIds(response, versionField != null));
    }

    @Override
    public CompletionStage<List<Boolean>> bulkDelete(String index, List<SearchTransport.BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        return call(() -> client.bulk(OpenSearchRequests.bulkDeleteRequest(index, documents, refresh))).thenApply(OpenSearchRequests::deleted);
    }

    /**
     * Turns the checked exception the client declares on request submission into a failed stage.
     */
    private static <T> CompletionStage<T> call(Request<T> request) {
        try {
            return request.submit();
        } catch (IOException e) {
            return CompletableFuture.failedStage(new DataAccessException("OpenSearch request failed: " + e.getMessage(), e));
        } catch (RuntimeException e) {
            return CompletableFuture.failedStage(e);
        }
    }

    @FunctionalInterface
    private interface Request<T> {
        CompletionStage<T> submit() throws IOException;
    }

    /**
     * Reads the exception of the HttpClient 5 transport, in its own class so its classes are loaded only when present.
     */
    private static final class HttpClient5Status {

        static int status(Throwable failure) {
            return failure instanceof org.opensearch.client.transport.httpclient5.ResponseException e ? e.status() : 0;
        }
    }
}
