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
package io.micronaut.data.search.document.runtime;

import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.exceptions.OptimisticLockException;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The small client-facing SPI the document search runtime needs. Elasticsearch and OpenSearch each
 * implement it on top of their own Java client; query bodies are passed as JSON so no client type
 * appears in the shared runtime. The store transports report every failure of the store or of the
 * connection as a {@link io.micronaut.data.exceptions.DataAccessException}.
 *
 * @since 5.3.0
 */
@Experimental
public interface SearchTransport {

    /**
     * The Painless script of a bulk update that replaces the source of a stored document with the
     * {@value #REPLACE_SOURCE_PARAMETER} parameter; the update API rejects it for a missing document.
     */
    String REPLACE_SOURCE_SCRIPT = "ctx._source = params.doc";

    /**
     * The Painless script of a versioned bulk update that replaces the source with {@value #REPLACE_SOURCE_PARAMETER}
     * only when the stored {@value #VERSION_FIELD_PARAMETER} matches {@value #EXPECTED_VERSION_PARAMETER},
     * marking the operation {@code noop} otherwise; the update API rejects a missing document (HTTP 404),
     * ensuring a deleted document is never recreated.
     */
    String REPLACE_VERSIONED_SOURCE_SCRIPT = "def actual = ctx._source[params.versionField]; "
        + "if (actual instanceof Number && params.expectedVersion instanceof Number "
        + "&& ((Number) actual).longValue() == ((Number) params.expectedVersion).longValue()) { "
        + "ctx._source = params.doc } else { ctx.op = 'noop' }";

    /**
     * The parameter of {@link #REPLACE_SOURCE_SCRIPT} and {@link #REPLACE_VERSIONED_SOURCE_SCRIPT} holding the new source.
     */
    String REPLACE_SOURCE_PARAMETER = "doc";

    /**
     * The parameter of {@link #REPLACE_VERSIONED_SOURCE_SCRIPT} holding the stored version field name.
     */
    String VERSION_FIELD_PARAMETER = "versionField";

    /**
     * The parameter of {@link #REPLACE_VERSIONED_SOURCE_SCRIPT} holding the expected stored version.
     */
    String EXPECTED_VERSION_PARAMETER = "expectedVersion";

    /**
     * Runs a search.
     *
     * @param index The index
     * @param body The request body JSON with {@code query}, {@code sort}, {@code from} and {@code size}
     * @return The hits
     */
    SearchHits search(String index, String body);

    /**
     * Counts the documents matching a query.
     *
     * @param index The index
     * @param body The request body JSON holding {@code query}
     * @return The count
     */
    long count(String index, String body);

    /**
     * Indexes a document, replacing an existing one with the same id.
     *
     * @param index The index
     * @param id The document id, or {@code null} to let the store generate one
     * @param source The document
     * @param refresh The refresh policy
     * @return The document id
     */
    String index(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh);

    /**
     * Indexes a document with an external version: the store rejects the request with
     * {@link io.micronaut.data.exceptions.OptimisticLockException} when it already holds the document at
     * that version or a later one.
     *
     * @param index The index name
     * @param id The document id, or {@code null} to let the store assign one
     * @param source The document
     * @param version The external version, or {@code null} for an unconditional write
     * @param refresh The refresh policy
     * @return The document id
     */
    default String index(String index, @Nullable String id, Map<String, Object> source, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        if (version != null) {
            throw new UnsupportedOperationException("Versioned writes are not supported by " + getClass().getName());
        }
        return index(index, id, source, refresh);
    }

    /**
     * Indexes several documents in one request: a document marked {@link SearchTransport.BulkDocument#create()}
     * is a create-only write like {@link #create(String, String, Map, DocumentSearchConfiguration.Refresh)},
     * any other one a replacing write like
     * {@link #index(String, String, Map, Long, DocumentSearchConfiguration.Refresh)}, externally versioned
     * when it has a version. The default sends one
     * request per document and stops at the first failure.
     *
     * @param index The index name
     * @param documents The documents, in order
     * @param refresh The refresh policy
     * @return The document ids, in the same order
     * @throws BulkIndexException When the store rejected some of the documents and wrote the others
     * @throws io.micronaut.data.exceptions.OptimisticLockException When a rejected document conflicted with
     * the stored version; its cause is the {@link BulkIndexException} holding the ids of the written documents
     */
    default List<String> bulkIndex(String index, List<BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<String> ids = new java.util.ArrayList<>(documents.size());
        for (BulkDocument document : documents) {
            try {
                ids.add(document.create()
                    ? create(index, document.id(), document.source(), refresh)
                    : index(index, document.id(), document.source(), document.version(), refresh));
            } catch (RuntimeException e) {
                throw BulkResponses.stopped(ids, documents.size(), e);
            }
        }
        return ids;
    }

    /**
     * Replaces the source of several existing documents in one request, as the updates of entities do: a document
     * with a version is written with that external version, so a newer stored document rejects it, and one without a
     * version replaces the stored document only if there is one, as an update does not create a document. The
     * default sends one request per document, reading a document without a version first, and stops at the first
     * failure; the store transports send one bulk request that replaces each source atomically.
     *
     * @param index The index name
     * @param documents The documents, in order
     * @param refresh The refresh policy
     * @return The id of each replaced document, in the same order, {@code null} for one the store does not hold
     * @throws BulkIndexException When the store rejected some of the documents and wrote the others
     * @throws io.micronaut.data.exceptions.OptimisticLockException When a rejected document conflicted with the
     * stored version; its cause is the {@link BulkIndexException} holding the ids of the written documents
     */
    default List<@Nullable String> bulkUpdate(String index, List<BulkDocument> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<@Nullable String> ids = new java.util.ArrayList<>(documents.size());
        for (BulkDocument document : documents) {
            String id = Objects.requireNonNull(document.id(), "id");
            try {
                if (document.version() == null && getHit(index, id) == null) {
                    ids.add(null);
                } else {
                    ids.add(index(index, id, document.source(), document.version(), refresh));
                }
            } catch (RuntimeException e) {
                throw BulkResponses.stopped(ids, documents.size(), e);
            }
        }
        return ids;
    }

    /**
     * Replaces the sources of existing documents in one request when the transport supports it, never
     * creating a document the store does not hold. When {@code versionField} is non-{@code null}, each
     * document carries its expected stored version in {@link BulkDocument#version()} and is only replaced
     * when the stored {@code versionField} matches; missing (deleted) documents and version mismatches
     * fail with {@link OptimisticLockException} (caused by {@link BulkIndexException} when the bulk request
     * rejects items). When {@code versionField} is {@code null}, delegates to
     * {@link #bulkUpdate(String, List, DocumentSearchConfiguration.Refresh)}.
     *
     * @param index The index name
     * @param documents The documents, in order
     * @param versionField The persisted version property name when checking versions, or {@code null} for unversioned updates
     * @param refresh The refresh policy
     * @return The id of each replaced document, {@code null} for an unversioned document the store does not hold
     */
    default List<@Nullable String> bulkUpdate(String index, List<BulkDocument> documents, @Nullable String versionField, DocumentSearchConfiguration.Refresh refresh) {
        if (versionField == null) {
            return bulkUpdate(index, documents, refresh);
        }
        List<@Nullable String> ids = new java.util.ArrayList<>(documents.size());
        for (BulkDocument document : documents) {
            String id = Objects.requireNonNull(document.id(), "id");
            try {
                SearchHit hit = getHit(index, id);
                if (hit == null) {
                    throw new OptimisticLockException("Document " + id + " does not exist in index " + index);
                }
                Object actualVersion = hit.source().get(versionField);
                Long expectedVersion = document.version();
                if (expectedVersion == null || !(actualVersion instanceof Number actualNumber) || actualNumber.longValue() != expectedVersion) {
                    throw new OptimisticLockException("Version conflict for document " + id + " in index " + index);
                }
                Object nextVersion = document.source().get(versionField);
                Long updatedVersion = nextVersion instanceof Number n ? n.longValue() : expectedVersion + 1;
                ids.add(index(index, id, document.source(), updatedVersion, refresh));
            } catch (RuntimeException e) {
                throw BulkResponses.stopped(ids, documents.size(), e);
            }
        }
        return ids;
    }

    /**
     * Deletes several documents in one request, each checked against its version like
     * {@link #delete(String, String, Long, DocumentSearchConfiguration.Refresh)}. The default sends one request per
     * document and stops at the first failure.
     *
     * @param index The index name
     * @param documents The documents to delete, in order
     * @param refresh The refresh policy
     * @return Whether each document was deleted, in the same order; {@code false} for one the store does not hold
     * @throws BulkIndexException When the store rejected some of the deletes and ran the others; its ids are the
     * ids of the deleted documents, {@code null} for the others
     * @throws io.micronaut.data.exceptions.OptimisticLockException When a stored document was newer than the
     * version of its delete; its cause is the {@link BulkIndexException}
     */
    default List<Boolean> bulkDelete(String index, List<BulkDelete> documents, DocumentSearchConfiguration.Refresh refresh) {
        List<Boolean> deleted = new java.util.ArrayList<>(documents.size());
        List<@Nullable String> ids = new java.util.ArrayList<>(documents.size());
        for (BulkDelete document : documents) {
            try {
                boolean removed = delete(index, document.id(), document.version(), refresh);
                deleted.add(removed);
                ids.add(removed ? document.id() : null);
            } catch (RuntimeException e) {
                throw BulkResponses.stopped(ids, documents.size(), e);
            }
        }
        return deleted;
    }

    /**
     * Indexes a new document, failing when a document with the same id exists. The default replaces
     * like {@link #index(String, String, Map, DocumentSearchConfiguration.Refresh)}; the store
     * transports override it with a create-only write.
     *
     * @param index The index
     * @param id The document id, or {@code null} to let the store generate one
     * @param source The document
     * @param refresh The refresh policy
     * @return The document id
     * @throws io.micronaut.data.exceptions.DataAccessException When a document with the id exists
     */
    default String create(String index, @Nullable String id, Map<String, Object> source, DocumentSearchConfiguration.Refresh refresh) {
        return index(index, id, source, refresh);
    }

    /**
     * The failure of a create-only write as a {@link io.micronaut.data.exceptions.DataAccessException}: one
     * saying the document exists when the store reports a conflict (HTTP 409), one wrapping the store's own
     * exception otherwise.
     *
     * @param index The index
     * @param id The document id
     * @param status The HTTP status the store answered with
     * @param failure The store's exception
     * @return The exception to throw
     */
    static RuntimeException createFailure(String index, @Nullable String id, int status, RuntimeException failure) {
        if (status == 409) {
            return new io.micronaut.data.exceptions.DataAccessException("A document with id " + id + " already exists in index " + index, failure);
        }
        return new io.micronaut.data.exceptions.DataAccessException("Cannot create the document with id " + id + " in index " + index + ": " + failure.getMessage(), failure);
    }

    /**
     * Gets a document by id.
     *
     * @param index The index
     * @param id The id
     * @return The document, or {@code null} when absent
     */
    @Nullable
    Map<String, Object> get(String index, String id);

    /**
     * Reads a document with its version.
     *
     * @param index The index name
     * @param id The document id
     * @return The hit, or {@code null} when not found
     */
    @Nullable
    default SearchHit getHit(String index, String id) {
        Map<String, Object> source = get(index, id);
        return source == null ? null : new SearchHit(id, null, source);
    }

    /**
     * Deletes a document by id.
     *
     * @param index The index
     * @param id The id
     * @param refresh The refresh policy
     * @return Whether a document was deleted
     */
    boolean delete(String index, String id, DocumentSearchConfiguration.Refresh refresh);

    /**
     * Deletes a document only if the store holds it at the given external version or an earlier one.
     *
     * @param index The index
     * @param id The id
     * @param version The version the entity was read at, or {@code null} for an unconditional delete
     * @param refresh The refresh policy
     * @return Whether a document was deleted
     * @throws io.micronaut.data.exceptions.OptimisticLockException When the stored document is newer
     */
    default boolean delete(String index, String id, @Nullable Long version, DocumentSearchConfiguration.Refresh refresh) {
        if (version != null) {
            throw new UnsupportedOperationException("Versioned deletes are not supported by " + getClass().getName());
        }
        return delete(index, id, refresh);
    }

    /**
     * Deletes the documents matching a query.
     *
     * @param index The index
     * @param body The request body JSON holding {@code query}
     * @param refresh The refresh policy
     * @return The number of deleted documents
     */
    long deleteByQuery(String index, String body, DocumentSearchConfiguration.Refresh refresh);

    /**
     * @param index The index
     * @return Whether the index exists
     */
    boolean indexExists(String index);

    /**
     * The field mapping of a {@link io.micronaut.data.model.vector.Vector} property, or {@code null} to
     * leave the field to dynamic mapping.
     *
     * @param dimensions The vector dimension, or {@code -1} when the entity declares none
     * @return The mapping of the field
     */
    @Nullable
    default Map<String, Object> vectorFieldMapping(int dimensions) {
        return null;
    }

    /**
     * Index settings every index of this store needs, empty by default.
     *
     * @return The settings
     */
    default Map<String, Object> indexSettings() {
        return Map.of();
    }

    /**
     * Index settings the index of an entity with a vector property needs on top of {@link #indexSettings()}, in
     * nested form so declared settings merge with them, empty by default.
     *
     * @return The settings
     */
    default Map<String, Object> vectorIndexSettings() {
        return Map.of();
    }

    /**
     * Creates an index.
     *
     * @param index The index
     * @param body The request body JSON with {@code mappings} and optionally {@code settings}
     */
    void createIndex(String index, String body);

    /**
     * Deletes an index with its documents.
     *
     * @param index The index name
     * @since 5.3.0
     */
    void deleteIndex(String index);

    /**
     * Refreshes an index, so the documents indexed so far are searchable.
     *
     * @param index The index name
     * @since 5.3.0
     */
    void refresh(String index);

    /**
     * The non-blocking transport over the same cluster, which the reactive and async repositories use. A store
     * without one returns {@code null}; its reactive repositories then use the {@link AsyncSearchTransport}
     * bean of the same name, if any, or run this transport on the IO executor.
     *
     * @return The async transport, or {@code null}
     */
    @Nullable
    default AsyncSearchTransport async() {
        return null;
    }

    /**
     * A document of a bulk request.
     *
     * @param id The document id, or {@code null} to let the store assign one
     * @param source The document
     * @param version The external version, or {@code null} for an unconditional write
     * @param create Whether the write fails when a document with the id exists, rather than replacing it
     */
    record BulkDocument(@Nullable String id, Map<String, Object> source, @Nullable Long version, boolean create) {

        /**
         * A new document, created only when no document has the id, or written at its version.
         *
         * @param id The document id, or {@code null}
         * @param source The document
         * @param version The external version, or {@code null}
         */
        public BulkDocument(@Nullable String id, Map<String, Object> source, @Nullable Long version) {
            this(id, source, version, version == null);
        }

        /**
         * @param id The document id, or {@code null}
         * @param source The document
         */
        public BulkDocument(@Nullable String id, Map<String, Object> source) {
            this(id, source, null);
        }

        /**
         * @param id The document id, or {@code null}
         * @param source The document
         * @return A create-only bulk document
         */
        public static BulkDocument create(@Nullable String id, Map<String, Object> source) {
            return new BulkDocument(id, source, null, true);
        }

        /**
         * @param id The document id, or {@code null}
         * @param source The document
         * @param version The external version, or {@code null}
         * @return An indexed bulk document
         */
        public static BulkDocument index(@Nullable String id, Map<String, Object> source, @Nullable Long version) {
            return new BulkDocument(id, source, version, false);
        }
    }

    /**
     * A document of a bulk delete.
     *
     * @param id The document id
     * @param version The version the entity was read at, or {@code null} for an unconditional delete
     */
    record BulkDelete(String id, @Nullable Long version) {
    }

    /**
     * One search hit.
     *
     * @param id The document id
     * @param score The relevance score, or {@code null} when the search was not scored
     * @param source The document
     * @param highlights The highlighted fragments by field, empty when none were requested
     * @param version The document version, or {@code null} when it was not requested
     * @param sort The sort values of the hit, empty when the search was not sorted
     */
    record SearchHit(String id,
                     @Nullable Double score,
                     Map<String, Object> source,
                     Map<String, List<String>> highlights,
                     @Nullable Long version,
                     List<Object> sort) {

        public SearchHit {
            highlights = highlights == null ? Map.of() : highlights;
            sort = sort == null ? List.of() : sort;
        }

        public SearchHit(String id, @Nullable Double score, Map<String, Object> source) {
            this(id, score, source, Map.of(), null, List.of());
        }

        public SearchHit(String id, @Nullable Double score, Map<String, Object> source, Map<String, List<String>> highlights) {
            this(id, score, source, highlights, null, List.of());
        }
    }

    /**
     * The hits of a search.
     *
     * @param hits The hits in result order
     * @param total The total number of matching documents
     * @param maxScore The highest score, or {@code null}
     */
    record SearchHits(List<SearchHit> hits, long total, @Nullable Double maxScore) {
    }
}
