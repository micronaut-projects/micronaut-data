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
package io.micronaut.data.search.document.conf;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.runtime.config.SchemaGenerate;
import org.jspecify.annotations.Nullable;

/**
 * Configuration of the document search stores.
 *
 * @since 5.3.0
 */
@Experimental
@ConfigurationProperties(DocumentSearchConfiguration.PREFIX)
public class DocumentSearchConfiguration {

    /**
     * The configuration prefix.
     */
    public static final String PREFIX = "micronaut.data.search";

    /**
     * The property enabling index creation on startup.
     */
    public static final String CREATE_INDEXES_PROPERTY = PREFIX + ".create-indexes";

    /**
     * The default of {@link #getMaxResults()}.
     */
    public static final int DEFAULT_MAX_RESULTS = 10_000;

    /**
     * The default of {@link #getVectorMaxResults()}.
     */
    public static final int DEFAULT_VECTOR_MAX_RESULTS = 100;

    /**
     * The default number of documents of one bulk request.
     */
    public static final int DEFAULT_BULK_SIZE = 1000;

    @Nullable
    private String indexPrefix;
    private Refresh refresh = Refresh.WAIT_FOR;
    private boolean createIndexes = true;
    private SchemaGenerate schemaGenerate = SchemaGenerate.CREATE;
    private int maxResults = DEFAULT_MAX_RESULTS;
    private int vectorMaxResults = DEFAULT_VECTOR_MAX_RESULTS;
    private boolean uniqueResultOnFindOne;
    private int bulkSize = DEFAULT_BULK_SIZE;

    /**
     * @return A prefix added to every index name, for per-environment naming
     */
    @Nullable
    public String getIndexPrefix() {
        return indexPrefix;
    }

    /**
     * Prefix added to every index name for per-environment naming.
     *
     * @param indexPrefix A prefix added to every index name. It is trusted configuration that goes into
     *                    request paths; the resulting names are checked against the index naming rules
     */
    public void setIndexPrefix(@Nullable String indexPrefix) {
        this.indexPrefix = indexPrefix;
    }

    /**
     * @return How writes are made visible to searches. Defaults to {@code WAIT_FOR}
     */
    public Refresh getRefresh() {
        return refresh;
    }

    /**
     * Policy controlling how writes become visible to searches (defaults to WAIT_FOR).
     *
     * @param refresh How writes are made visible to searches
     */
    public void setRefresh(Refresh refresh) {
        this.refresh = refresh;
    }

    /**
     * @return Whether indexes of searchable entities are created on startup. Defaults to true
     */
    public boolean isCreateIndexes() {
        return createIndexes;
    }

    /**
     * @return How the indexes of searchable entities are generated on startup: {@code CREATE} (the default)
     * creates the missing ones, {@code CREATE_DROP} drops and recreates them, deleting the stored documents,
     * and {@code NONE} leaves them alone
     */
    public SchemaGenerate getSchemaGenerate() {
        return createIndexes ? schemaGenerate : SchemaGenerate.NONE;
    }

    /**
     * How indexes of searchable entities are generated on startup: CREATE (default), CREATE_DROP, or NONE.
     *
     * @param schemaGenerate How the indexes are generated on startup
     */
    public void setSchemaGenerate(SchemaGenerate schemaGenerate) {
        this.schemaGenerate = schemaGenerate;
    }

    /**
     * Whether indexes of searchable entities are created on startup (defaults to true).
     *
     * @param createIndexes Whether indexes are created on startup
     */
    public void setCreateIndexes(boolean createIndexes) {
        this.createIndexes = createIndexes;
    }

    /**
     * @return The most hits a query without a {@code Pageable} or limit fetches and deserializes,
     * 10000 by default, the stores' default {@code index.max_result_window}
     */
    public int getMaxResults() {
        return maxResults;
    }

    /**
     * Maximum number of hits fetched by a query without a Pageable or limit (defaults to 10000).
     *
     * @param maxResults The most hits an unpaged query fetches; a lower value bounds the memory a query
     *                   can use, a higher one needs a larger {@code index.max_result_window} on the index
     */
    public void setMaxResults(int maxResults) {
        if (maxResults < 1) {
            throw new IllegalArgumentException("micronaut.data.search.max-results must be positive, got " + maxResults);
        }
        this.maxResults = maxResults;
    }

    /**
     * @return The most nearest neighbours a vector search without a {@code Pageable} or limit returns, the {@code k} of
     * its {@code knn} query, 100 by default and at most {@code max-results}.
     * Every neighbour costs a graph search and the transfer of its vector, so it is far lower than the max-results
     * ceiling of the other queries
     */
    public int getVectorMaxResults() {
        return vectorMaxResults;
    }

    /**
     * Maximum number of nearest neighbours returned by an unpaged vector search (defaults to 100, at most max-results).
     *
     * @param vectorMaxResults The most nearest neighbours an unpaged vector search returns, at least 1
     */
    public void setVectorMaxResults(int vectorMaxResults) {
        if (vectorMaxResults < 1) {
            throw new IllegalArgumentException("micronaut.data.search.vector-max-results must be positive, got " + vectorMaxResults);
        }
        this.vectorMaxResults = vectorMaxResults;
    }

    /**
     * @return Whether a query for one entity fails with a {@code NonUniqueResultException} when it
     * matches more than one document, as Jakarta Data requires; by default it returns the first hit
     */
    public boolean isUniqueResultOnFindOne() {
        return uniqueResultOnFindOne;
    }

    /**
     * Whether a single-result query fails with NonUniqueResultException when more than one document matches (defaults to false).
     *
     * @param uniqueResultOnFindOne Whether a query for one entity fails when it matches more than one
     *                              document, which fetches a second hit to find out
     */
    public void setUniqueResultOnFindOne(boolean uniqueResultOnFindOne) {
        this.uniqueResultOnFindOne = uniqueResultOnFindOne;
    }

    /**
     * @return The largest number of documents a {@code saveAll} sends in one bulk request; a larger
     * batch is sent as several requests in sequence. Defaults to 1000
     */
    public int getBulkSize() {
        return bulkSize;
    }

    /**
     * Maximum number of documents sent in a single bulk write request (defaults to 1000).
     *
     * @param bulkSize The largest number of documents of one bulk request, at least 1
     */
    public void setBulkSize(int bulkSize) {
        if (bulkSize < 1) {
            throw new IllegalArgumentException("The bulk size must be at least 1, was " + bulkSize);
        }
        this.bulkSize = bulkSize;
    }

    /**
     * The refresh policy of writes.
     */
    public enum Refresh {
        /**
         * Return at once; the write becomes searchable on the next periodic refresh.
         */
        NONE,
        /**
         * Wait until the write is searchable.
         */
        WAIT_FOR,
        /**
         * Refresh the shard at once.
         */
        TRUE
    }
}
