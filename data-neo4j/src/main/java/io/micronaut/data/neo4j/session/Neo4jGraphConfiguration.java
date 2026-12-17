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
package io.micronaut.data.neo4j.session;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.annotation.Experimental;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The configuration of Micronaut Data Neo4j, under {@code micronaut.data.neo4j}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@ConfigurationProperties(Neo4jGraphConfiguration.PREFIX)
public final class Neo4jGraphConfiguration {

    /**
     * The prefix of the configuration.
     */
    public static final String PREFIX = "micronaut.data.neo4j";

    /**
     * The name of the driver of Micronaut Neo4j.
     */
    public static final String DEFAULT_DRIVER = "default";

    /**
     * The default number of times a top-level transaction retries after a {@code TransientException}.
     */
    public static final int DEFAULT_MAX_TRANSACTION_RETRIES = 3;

    /**
     * The default initial backoff delay between retries of a top-level transaction.
     */
    public static final Duration DEFAULT_TRANSACTION_RETRY_DELAY = Duration.ofMillis(50);

    private @Nullable String database;
    private Map<String, String> databases = new LinkedHashMap<>();
    private boolean bookmarks = true;
    private boolean createIndexes;
    private int maxTransactionRetries = DEFAULT_MAX_TRANSACTION_RETRIES;
    private Duration transactionRetryDelay = DEFAULT_TRANSACTION_RETRY_DELAY;

    /**
     * @return The database of the default driver, or null for the default database of the server
     */
    public @Nullable String getDatabase() {
        return database;
    }

    /**
     * @param database The database of the default driver, or null for the default database of the server
     */
    public void setDatabase(@Nullable String database) {
        this.database = database;
    }

    /**
     * @return The databases of the configured drivers, by driver name
     */
    public Map<String, String> getDatabases() {
        return databases;
    }

    /**
     * @param databases The databases of the configured drivers, by driver name
     */
    public void setDatabases(@Nullable Map<String, String> databases) {
        this.databases = databases == null ? new LinkedHashMap<>() : databases;
    }

    /**
     * @return Whether the sessions of a database share a bookmark manager, so that each one sees the writes of the
     * sessions before it. Defaults to {@code true}.
     */
    public boolean isBookmarks() {
        return bookmarks;
    }

    /**
     * @param bookmarks Whether the sessions of a database share a bookmark manager
     */
    public void setBookmarks(boolean bookmarks) {
        this.bookmarks = bookmarks;
    }

    /**
     * @return Whether the indexes and unique constraints of the entities are created at startup. Defaults to
     * {@code false}.
     */
    public boolean isCreateIndexes() {
        return createIndexes;
    }

    /**
     * @param createIndexes Whether the indexes and unique constraints of the entities are created at startup
     */
    public void setCreateIndexes(boolean createIndexes) {
        this.createIndexes = createIndexes;
    }

    /**
     * @return The maximum number of retries for a top-level transaction that fails with a transient Neo4j error.
     * Defaults to {@value #DEFAULT_MAX_TRANSACTION_RETRIES}.
     * @since 5.3.0
     */
    public int getMaxTransactionRetries() {
        return maxTransactionRetries;
    }

    /**
     * @param maxTransactionRetries The maximum number of retries, zero to disable retries
     * @since 5.3.0
     */
    public void setMaxTransactionRetries(int maxTransactionRetries) {
        if (maxTransactionRetries < 0) {
            throw new IllegalArgumentException(PREFIX + ".max-transaction-retries must not be negative, but was " + maxTransactionRetries);
        }
        this.maxTransactionRetries = maxTransactionRetries;
    }

    /**
     * @return The initial delay before retrying a top-level transaction that failed with a transient Neo4j error
     * @since 5.3.0
     */
    public Duration getTransactionRetryDelay() {
        return transactionRetryDelay;
    }

    /**
     * @param transactionRetryDelay The initial retry delay, zero or positive
     * @since 5.3.0
     */
    public void setTransactionRetryDelay(Duration transactionRetryDelay) {
        Objects.requireNonNull(transactionRetryDelay, PREFIX + ".transaction-retry-delay must not be null");
        if (transactionRetryDelay.isNegative()) {
            throw new IllegalArgumentException(PREFIX + ".transaction-retry-delay must not be negative");
        }
        this.transactionRetryDelay = transactionRetryDelay;
    }

    /**
     * The database the sessions of a driver use when no tenant names another: {@link #getDatabase()} for the
     * default driver, and the entry of {@link #getDatabases()} for a configured driver.
     *
     * @param driverName The name of the driver
     * @return The database, or null for the default database of the server
     */
    public @Nullable String databaseOf(String driverName) {
        String value = DEFAULT_DRIVER.equals(driverName) ? database : databases.get(driverName);
        return value == null || value.isBlank() ? null : value;
    }
}
