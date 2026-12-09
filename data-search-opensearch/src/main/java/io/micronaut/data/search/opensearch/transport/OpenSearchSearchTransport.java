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
import io.micronaut.core.annotation.TypeHint;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.AsyncSearchTransport;
import io.micronaut.data.search.document.runtime.SearchTransport;
import org.jspecify.annotations.Nullable;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.json.JsonpMapper;
import org.opensearch.client.opensearch.OpenSearchAsyncClient;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpType;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch._types.mapping.TypeMapping;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.indices.IndexSettings;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * {@link SearchTransport} over the OpenSearch Java client provided by {@code micronaut-opensearch}, created
 * by the {@link io.micronaut.data.search.opensearch.operations.OpenSearchRepositoryOperations} of each client.
 * The JSON bodies are parsed with the client's own mapper into typed requests.
 *
 * @since 5.3.0
 */
@Internal
// JsonData.to finds the deserializer of each parsed clause type through its public static _DESERIALIZER field, by reflection
@TypeHint(value = {SearchRequest.class, Query.class, IndexSettings.class, TypeMapping.class},
    accessType = TypeHint.AccessType.ALL_PUBLIC_FIELDS)
public final class OpenSearchSearchTransport implements SearchTransport {

    private final OpenSearchClient client;
    private final JsonpMapper mapper;
    private final OpenSearchAsyncSearchTransport async;

    /**
     * @param client The client
     */
    public OpenSearchSearchTransport(OpenSearchClient client) {
        this.client = client;
        this.mapper = client._transport().jsonpMapper();
        // the async client over the transport of the blocking one, so both talk to the same cluster
        this.async = new OpenSearchAsyncSearchTransport(new OpenSearchAsyncClient(client._transport(), client._transportOptions()));
    }

    @Override
    public AsyncSearchTransport async() {
        return async;
    }

    @Override
    public SearchHits search(String index, String body) {
        try {
            return OpenSearchRequests.toHits(client.search(OpenSearchRequests.searchRequest(mapper, index, body), Map.class));
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch search failed: " + e.getMessage(), e);
        }
    }

    @Override
    public long count(String index, String body) {
        try {
            Query query = query(parse(body));
            return client.count(c -> c.index(index).query(query)).count();
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch count failed: " + e.getMessage(), e);
        }
    }

    @Override
    public String index(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return index(index, id, source, null, refresh);
    }

    @Override
    public String index(String index, @Nullable String id, Map<String, Object> source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.index(i -> OpenSearchRequests.indexRequest(i, index, id, source, version, refresh)).id();
        } catch (IOException | RuntimeException e) {
            throw OpenSearchRequests.conflictOrFailure(e, id, "index");
        }
    }

    @Override
    @Nullable
    public SearchHit getHit(String index, String id) {
        try {
            var response = client.get(g -> g.index(index).id(id), Map.class);
            return response.found() ? new SearchHit(id, null, OpenSearchRequests.source(response.source()), Map.of(), response.version(), List.of()) : null;
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch get failed: " + e.getMessage(), e);
        }
    }

    @Override
    public List<String> bulkIndex(String index, List<BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return OpenSearchRequests.bulkIds(client.bulk(OpenSearchRequests.bulkRequest(index, documents, refresh)));
        } catch (IOException | RuntimeException e) {
            throw OpenSearchRequests.conflictOrFailure(e, null, "bulk");
        }
    }

    @Override
    public List<@Nullable String> bulkUpdate(String index, List<BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return bulkUpdate(index, documents, null, refresh);
    }

    @Override
    public List<@Nullable String> bulkUpdate(String index, List<BulkDocument> documents, @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        return OpenSearchRequests.updatedIds(bulk(OpenSearchRequests.bulkUpdateRequest(index, documents, versionField, refresh)), versionField != null);
    }

    @Override
    public List<Boolean> bulkDelete(String index, List<BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        return OpenSearchRequests.deleted(bulk(OpenSearchRequests.bulkDeleteRequest(index, documents, refresh)));
    }

    private BulkResponse bulk(BulkRequest request) {
        try {
            return client.bulk(request);
        } catch (IOException | RuntimeException e) {
            throw OpenSearchRequests.conflictOrFailure(e, null, "bulk");
        }
    }

    @Override
    public String create(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.index(i -> i.index(index).id(id).opType(OpType.Create).document(source).refresh(refresh(refresh))).id();
        } catch (OpenSearchException e) {
            throw SearchTransport.createFailure(index, id, e.status(), e);
        } catch (IOException e) {
            throw new DataAccessException("OpenSearch index failed: " + e.getMessage(), e);
        }
    }

    @Override
    @Nullable
    public Map<String, Object> get(String index, String id) {
        try {
            var response = client.get(g -> g.index(index).id(id), Map.class);
            return response.found() ? OpenSearchRequests.source(response.source()) : null;
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch get failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean delete(String index, String id, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.delete(d -> d.index(index).id(id).refresh(refresh(refresh))).result().jsonValue().equals("deleted");
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch delete failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean delete(String index, String id, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.delete(d -> OpenSearchRequests.deleteRequest(d, index, id, version, refresh)).result().jsonValue().equals("deleted");
        } catch (IOException | RuntimeException e) {
            throw OpenSearchRequests.conflictOrFailure(e, id, "delete");
        }
    }

    @Override
    public long deleteByQuery(String index, String body, DocumentSearchConfiguration.Refresh refresh) {
        try {
            Query query = query(parse(body));
            // delete_by_query only accepts true or false, not wait_for
            return OpenSearchRequests.deletedByQuery(client.deleteByQuery(d -> d.index(index).query(query).refresh(OpenSearchRequests.deleteByQueryRefresh(refresh))));
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch delete by query failed: " + e.getMessage(), e);
        }
    }

    @Override
    @Nullable
    public Map<String, Object> vectorFieldMapping(int dimensions) {
        return OpenSearchRequests.knnVectorMapping(dimensions);
    }

    @Override
    public Map<String, Object> vectorIndexSettings() {
        return OpenSearchRequests.KNN_SETTINGS;
    }

    @Override
    public boolean indexExists(String index) {
        try {
            return client.indices().exists(e -> e.index(index)).value();
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch index exists failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void createIndex(String index, String body) {
        try {
            Map<String, Object> parsed = parse(body);
            Object mappings = parsed.get("mappings");
            Object settings = parsed.get("settings");
            client.indices().create(c -> {
                c.index(index);
                if (settings != null) {
                    c.settings(JsonData.of(settings, mapper).to(IndexSettings.class, mapper));
                }
                if (mappings != null) {
                    c.mappings(JsonData.of(mappings, mapper).to(TypeMapping.class, mapper));
                }
                return c;
            });
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch create index failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void deleteIndex(String index) {
        try {
            client.indices().delete(d -> d.index(index));
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch delete index failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void refresh(String index) {
        try {
            client.indices().refresh(r -> r.index(index));
        } catch (IOException | OpenSearchException e) {
            throw new DataAccessException("OpenSearch refresh failed: " + e.getMessage(), e);
        }
    }

    private Map<String, Object> parse(String body) {
        return OpenSearchRequests.parse(mapper, body);
    }

    private Query query(Map<String, Object> body) {
        return OpenSearchRequests.query(mapper, body);
    }

    private static Refresh refresh(DocumentSearchConfiguration.Refresh refresh) {
        return OpenSearchRequests.refresh(refresh);
    }
}
