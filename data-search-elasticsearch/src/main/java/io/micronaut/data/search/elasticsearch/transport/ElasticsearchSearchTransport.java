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
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.OpType;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.CountRequest;
import co.elastic.clients.elasticsearch.core.DeleteByQueryRequest;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.indices.CreateIndexRequest;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.TypeHint;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.AsyncSearchTransport;
import io.micronaut.data.search.document.runtime.SearchTransport;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

/**
 * {@link SearchTransport} over the Elasticsearch Java client provided by {@code micronaut-elasticsearch}, created
 * by the {@link io.micronaut.data.search.elasticsearch.operations.ElasticsearchRepositoryOperations} of each client.
 *
 * @since 5.3.0
 */
@Internal
// withJson finds each request's deserializer through its public static _DESERIALIZER field, by reflection
@TypeHint(value = {SearchRequest.class, CountRequest.class, DeleteByQueryRequest.class, CreateIndexRequest.class},
    accessType = TypeHint.AccessType.ALL_PUBLIC_FIELDS)
public final class ElasticsearchSearchTransport implements SearchTransport {

    private final ElasticsearchClient client;
    private final ElasticsearchAsyncSearchTransport async;

    /**
     * @param client The client
     */
    public ElasticsearchSearchTransport(ElasticsearchClient client) {
        this.client = client;
        // the async client over the transport of the blocking one, so both talk to the same cluster
        this.async = new ElasticsearchAsyncSearchTransport(new ElasticsearchAsyncClient(client._transport(), client._transportOptions()));
    }

    @Override
    public AsyncSearchTransport async() {
        return async;
    }

    @Override
    public SearchHits search(String index, String body) {
        try {
            return ElasticsearchAsyncSearchTransport.toHits(client.search(s -> s.index(index).withJson(new StringReader(body)), Map.class));
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch search failed: " + e.getMessage(), e);
        }
    }

    @Override
    public long count(String index, String body) {
        try {
            return client.count(c -> c.index(index).withJson(new StringReader(body))).count();
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch count failed: " + e.getMessage(), e);
        }
    }

    @Override
    public String index(String index, @Nullable String id, Map<String, Object> source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.index(i -> ElasticsearchAsyncSearchTransport.indexRequest(i, index, id, source, version, refresh)).id();
        } catch (IOException | RuntimeException e) {
            throw ElasticsearchAsyncSearchTransport.conflictOrFailure(e, id, "index");
        }
    }

    @Override
    public List<String> bulkIndex(String index, List<BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        BulkRequest request = ElasticsearchAsyncSearchTransport.bulkRequest(index, documents, refresh);
        BulkResponse response;
        try {
            response = client.bulk(request);
        } catch (IOException | RuntimeException e) {
            throw ElasticsearchAsyncSearchTransport.conflictOrFailure(e, null, "bulk");
        }
        return ElasticsearchAsyncSearchTransport.bulkIds(response);
    }

    @Override
    public List<@Nullable String> bulkUpdate(String index, List<BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        return bulkUpdate(index, documents, null, refresh);
    }

    @Override
    public List<@Nullable String> bulkUpdate(String index, List<BulkDocument> documents, @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        return ElasticsearchAsyncSearchTransport.updatedIds(bulk(ElasticsearchAsyncSearchTransport.bulkUpdateRequest(index, documents, versionField, refresh)), versionField != null);
    }

    @Override
    public List<Boolean> bulkDelete(String index, List<BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        return ElasticsearchAsyncSearchTransport.deleted(bulk(ElasticsearchAsyncSearchTransport.bulkDeleteRequest(index, documents, refresh)));
    }

    private BulkResponse bulk(BulkRequest request) {
        try {
            return client.bulk(request);
        } catch (IOException | RuntimeException e) {
            throw ElasticsearchAsyncSearchTransport.conflictOrFailure(e, null, "bulk");
        }
    }

    @Override
    public String create(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.index(i -> i.index(index).id(id).opType(OpType.Create).document(source).refresh(refresh(refresh))).id();
        } catch (ElasticsearchException e) {
            throw SearchTransport.createFailure(index, id, e.status(), e);
        } catch (IOException e) {
            throw new DataAccessException("Elasticsearch index failed: " + e.getMessage(), e);
        }
    }

    @Override
    @Nullable
    public Map<String, Object> get(String index, String id) {
        try {
            var response = client.get(g -> g.index(index).id(id), Map.class);
            return response.found() ? ElasticsearchAsyncSearchTransport.source(response.source()) : null;
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch get failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean delete(String index, String id, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.delete(d -> d.index(index).id(id).refresh(refresh(refresh))).result().jsonValue().equals("deleted");
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch delete failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean delete(String index, String id, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return client.delete(d -> ElasticsearchAsyncSearchTransport.deleteRequest(d, index, id, version, refresh)).result().jsonValue().equals("deleted");
        } catch (IOException | RuntimeException e) {
            throw ElasticsearchAsyncSearchTransport.conflictOrFailure(e, id, "delete");
        }
    }

    @Override
    public long deleteByQuery(String index, String body, DocumentSearchConfiguration.Refresh refresh) {
        try {
            return ElasticsearchAsyncSearchTransport.deletedByQuery(client.deleteByQuery(d -> d.index(index).withJson(new StringReader(body)).refresh(refresh != DocumentSearchConfiguration.Refresh.NONE)));
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch delete by query failed: " + e.getMessage(), e);
        }
    }

    @Override
    public Map<String, Object> vectorFieldMapping(int dimensions) {
        Map<String, Object> mapping = new java.util.LinkedHashMap<>();
        mapping.put("type", "dense_vector");
        if (dimensions > 0) {
            mapping.put("dims", dimensions);
        }
        mapping.put("index", true);
        mapping.put("similarity", "cosine");
        return mapping;
    }

    @Override
    public boolean indexExists(String index) {
        try {
            return client.indices().exists(e -> e.index(index)).value();
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch index exists failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void createIndex(String index, String body) {
        try {
            client.indices().create(c -> c.index(index).withJson(new StringReader(body)));
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch create index failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void deleteIndex(String index) {
        try {
            client.indices().delete(d -> d.index(index));
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch delete index failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void refresh(String index) {
        try {
            client.indices().refresh(r -> r.index(index));
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch refresh failed: " + e.getMessage(), e);
        }
    }

    private static Refresh refresh(DocumentSearchConfiguration.Refresh refresh) {
        return ElasticsearchAsyncSearchTransport.refresh(refresh);
    }

    @Override
    public String index(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return index(index, id, source, null, refresh);
    }

    @Override
    @Nullable
    public SearchHit getHit(String index, String id) {
        try {
            var response = client.get(g -> g.index(index).id(id), Map.class);
            return response.found() ? new SearchHit(id, null, ElasticsearchAsyncSearchTransport.source(response.source()), Map.of(), response.version(), List.of()) : null;
        } catch (IOException | ElasticsearchException e) {
            throw new DataAccessException("Elasticsearch get failed: " + e.getMessage(), e);
        }
    }

}
