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

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Primary;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.qualifiers.Qualifiers;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.neo4j.driver.AuthToken;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Registers the drivers graph repositories can use: the driver of {@code micronaut-neo4j} as {@code default}, and one
 * driver per {@link Neo4jDriverConfiguration}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Factory
@Internal
final class Neo4jDriverRegistrations {

    private static final String DEFAULT = "default";

    @Singleton
    @Named(DEFAULT)
    @Primary
    @Requires(beans = Driver.class)
    Neo4jDriverRegistration defaultDriver(Driver driver, BeanContext beanContext) {
        // A configured driver named default would lose to this primary registration without ever being created
        if (beanContext.containsBean(Neo4jDriverConfiguration.class, Qualifiers.byName(DEFAULT))) {
            throw reservedName();
        }
        return new Neo4jDriverRegistration(DEFAULT, driver);
    }

    @EachBean(Neo4jDriverConfiguration.class)
    @Bean(preDestroy = "close")
    Neo4jDriverRegistration configuredDriver(Neo4jDriverConfiguration configuration) {
        String name = configuration.getName();
        String prefix = "micronaut.data.neo4j.drivers." + name;
        if (DEFAULT.equals(name)) {
            throw reservedName();
        }
        String username = configuration.getUsername();
        String password = configuration.getPassword();
        String bearerToken = configuration.getBearerToken();
        AuthToken authToken;
        if (bearerToken != null) {
            if (username != null || password != null) {
                throw new ConfigurationException("Neo4j driver [" + name + "] cannot configure both " + prefix + ".bearer-token and basic credentials");
            }
            authToken = AuthTokens.bearer(bearerToken);
        } else if (username == null && password == null) {
            authToken = AuthTokens.none();
        } else if (username != null && password != null) {
            authToken = AuthTokens.basic(username, password);
        } else {
            throw new ConfigurationException("Neo4j driver [" + name + "] needs both " + prefix + ".username and " + prefix + ".password, or neither for a server without authentication");
        }
        return new Neo4jDriverRegistration(name, GraphDatabase.driver(configuration.getUri(), authToken, driverConfig(configuration)));
    }

    private static Config driverConfig(Neo4jDriverConfiguration configuration) {
        Config.ConfigBuilder builder = Config.builder();
        Integer maxPoolSize = configuration.getMaxConnectionPoolSize();
        if (maxPoolSize != null) {
            builder.withMaxConnectionPoolSize(maxPoolSize);
        }
        Duration connectionTimeout = configuration.getConnectionTimeout();
        if (connectionTimeout != null) {
            builder.withConnectionTimeout(connectionTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        Duration acquisitionTimeout = configuration.getConnectionAcquisitionTimeout();
        if (acquisitionTimeout != null) {
            builder.withConnectionAcquisitionTimeout(acquisitionTimeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        Duration maxRetryTime = configuration.getMaxTransactionRetryTime();
        if (maxRetryTime != null) {
            builder.withMaxTransactionRetryTime(maxRetryTime.toMillis(), TimeUnit.MILLISECONDS);
        }
        Boolean encrypted = configuration.getEncrypted();
        if (Boolean.TRUE.equals(encrypted)) {
            builder.withEncryption();
        } else if (Boolean.FALSE.equals(encrypted)) {
            builder.withoutEncryption();
        }
        return builder.build();
    }

    /**
     * The default driver is the one of micronaut-neo4j, configured under neo4j.*, which also closes it.
     */
    private static ConfigurationException reservedName() {
        return new ConfigurationException("The Neo4j driver name [" + DEFAULT + "] is reserved for the driver of micronaut-neo4j: configure it under neo4j.* or rename micronaut.data.neo4j.drivers." + DEFAULT);
    }
}
