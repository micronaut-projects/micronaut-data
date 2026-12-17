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

import io.micronaut.context.annotation.EachProperty;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Experimental;
import org.jspecify.annotations.Nullable;

import java.time.Duration;

/**
 * The configuration of an additional Neo4j driver for graph repositories, under
 * {@code micronaut.data.neo4j.drivers.<name>}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Experimental
@EachProperty("micronaut.data.neo4j.drivers")
public final class Neo4jDriverConfiguration {

    private final String name;
    private String uri = "bolt://localhost:7687";
    private @Nullable String username;
    private @Nullable String password;
    private @Nullable String bearerToken;
    private @Nullable Integer maxConnectionPoolSize;
    private @Nullable Duration connectionTimeout;
    private @Nullable Duration connectionAcquisitionTimeout;
    private @Nullable Duration maxTransactionRetryTime;
    private @Nullable Boolean encrypted;

    /**
     * @param name The name of the driver
     */
    public Neo4jDriverConfiguration(@Parameter String name) {
        this.name = name;
    }

    /**
     * @return The name of the driver
     */
    public String getName() {
        return name;
    }

    /**
     * @return The URI of the server
     */
    public String getUri() {
        return uri;
    }

    /**
     * @param uri The URI of the server
     */
    public void setUri(String uri) {
        this.uri = uri;
    }

    /**
     * @return The user name, or null to connect without authentication
     */
    public @Nullable String getUsername() {
        return username;
    }

    /**
     * @param username The user name
     */
    public void setUsername(@Nullable String username) {
        this.username = username;
    }

    /**
     * @return The password
     */
    public @Nullable String getPassword() {
        return password;
    }

    /**
     * @param password The password
     */
    public void setPassword(@Nullable String password) {
        this.password = password;
    }

    /**
     * @return The bearer token for token-based authentication, or null
     * @since 5.3.0
     */
    public @Nullable String getBearerToken() {
        return bearerToken;
    }

    /**
     * @param bearerToken The bearer token for token-based authentication
     * @since 5.3.0
     */
    public void setBearerToken(@Nullable String bearerToken) {
        this.bearerToken = bearerToken;
    }

    /**
     * @return The maximum number of connections in the driver pool, or null for the driver default
     * @since 5.3.0
     */
    public @Nullable Integer getMaxConnectionPoolSize() {
        return maxConnectionPoolSize;
    }

    /**
     * @param maxConnectionPoolSize The maximum number of connections in the driver pool, greater than zero
     * @since 5.3.0
     */
    public void setMaxConnectionPoolSize(@Nullable Integer maxConnectionPoolSize) {
        if (maxConnectionPoolSize != null && maxConnectionPoolSize <= 0) {
            throw new IllegalArgumentException("max-connection-pool-size must be greater than zero, but was " + maxConnectionPoolSize);
        }
        this.maxConnectionPoolSize = maxConnectionPoolSize;
    }

    /**
     * @return The timeout for establishing a connection, or null for the driver default
     * @since 5.3.0
     */
    public @Nullable Duration getConnectionTimeout() {
        return connectionTimeout;
    }

    /**
     * @param connectionTimeout The timeout for establishing a connection
     * @since 5.3.0
     */
    public void setConnectionTimeout(@Nullable Duration connectionTimeout) {
        this.connectionTimeout = connectionTimeout;
    }

    /**
     * @return The maximum time to wait for a connection from the pool, or null for the driver default
     * @since 5.3.0
     */
    public @Nullable Duration getConnectionAcquisitionTimeout() {
        return connectionAcquisitionTimeout;
    }

    /**
     * @param connectionAcquisitionTimeout The maximum time to wait for a connection from the pool
     * @since 5.3.0
     */
    public void setConnectionAcquisitionTimeout(@Nullable Duration connectionAcquisitionTimeout) {
        this.connectionAcquisitionTimeout = connectionAcquisitionTimeout;
    }

    /**
     * @return The maximum time the driver retries transient errors in driver-managed transactions, or null for default
     * @since 5.3.0
     */
    public @Nullable Duration getMaxTransactionRetryTime() {
        return maxTransactionRetryTime;
    }

    /**
     * @param maxTransactionRetryTime The maximum time the driver retries transient errors
     * @since 5.3.0
     */
    public void setMaxTransactionRetryTime(@Nullable Duration maxTransactionRetryTime) {
        this.maxTransactionRetryTime = maxTransactionRetryTime;
    }

    /**
     * @return Whether TLS encryption is enabled, or null to let the URI scheme decide
     * @since 5.3.0
     */
    public @Nullable Boolean getEncrypted() {
        return encrypted;
    }

    /**
     * @param encrypted Whether TLS encryption is enabled
     * @since 5.3.0
     */
    public void setEncrypted(@Nullable Boolean encrypted) {
        this.encrypted = encrypted;
    }
}
