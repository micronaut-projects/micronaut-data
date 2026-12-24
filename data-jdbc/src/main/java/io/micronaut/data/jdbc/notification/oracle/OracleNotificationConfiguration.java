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
package io.micronaut.data.jdbc.notification.oracle;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Experimental;
import jakarta.inject.Inject;
import oracle.jdbc.OracleConnection;

import java.time.Duration;
import java.util.Objects;

/**
 * Global listener delivery settings for Oracle Database notifications.
 * Settings apply to every Oracle notification listener across all datasources.
 *
 * @since 5.3.0
 */
@Experimental
@Requires(classes = OracleConnection.class)
@ConfigurationProperties(OracleNotificationConfiguration.PREFIX)
public final class OracleNotificationConfiguration {

    /**
     * Configuration prefix for Oracle notifications.
     */
    public static final String PREFIX = "micronaut.data.jdbc.notifications.oracle";

    private int queueCapacity = 1000;
    private final RegistrationRecoveryConfiguration registrationRecovery;

    /**
     * Creates configuration with default recovery settings.
     */
    public OracleNotificationConfiguration() {
        this(new RegistrationRecoveryConfiguration());
    }

    /**
     * @param registrationRecovery The registration recovery settings
     */
    @Inject
    public OracleNotificationConfiguration(RegistrationRecoveryConfiguration registrationRecovery) {
        this.registrationRecovery = registrationRecovery;
    }

    /**
     * @return The registration recovery settings
     */
    public RegistrationRecoveryConfiguration getRegistrationRecovery() {
        return registrationRecovery;
    }

    /**
     * Returns the limit for waiting notifications per listener. Defaults to 1000.
     * A running callback is excluded. A notification that arrives when this many are already waiting
     * replaces the waiting data notifications and itself with one {@code INVALIDATE} event; the limit
     * counts notifications, not individual row changes.
     *
     * @return the positive notification queue capacity
     */
    public int getQueueCapacity() {
        return queueCapacity;
    }

    /**
     * Sets the limit for waiting notifications per listener.
     *
     * @param queueCapacity the positive notification queue capacity
     * @throws IllegalArgumentException if the capacity is less than one
     */
    public void setQueueCapacity(int queueCapacity) {
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("queue-capacity must be greater than or equal to one");
        }
        this.queueCapacity = queueCapacity;
    }

    /**
     * Global settings for recreating unavailable Oracle Database notification registrations.
     *
     * <p>These settings apply to every Oracle notification listener across all datasources. They do
     * not control listener-method retries or the JDBC driver's notification-connection retries.</p>
     */
    @Experimental
    @Requires(classes = OracleConnection.class)
    @ConfigurationProperties(RegistrationRecoveryConfiguration.PREFIX)
    public static final class RegistrationRecoveryConfiguration {
        /**
         * Configuration prefix for registration recovery.
         */
        public static final String PREFIX = "registration-recovery";

        private int maxRetries = -1;
        private Duration retryDelay = Duration.ofSeconds(1);
        private int retryDelayMultiplier = 2;
        private Duration maxRetryDelay = Duration.ofSeconds(60);

        /**
         * Returns the number of retries after the initial recovery attempt. Defaults to unlimited.
         *
         * @return the maximum number of retries, or {@code -1} for unlimited retries
         */
        public int getMaxRetries() {
            return maxRetries;
        }

        /**
         * Sets the number of retries after the initial recovery attempt. Zero allows only that initial attempt.
         *
         * @param maxRetries the non-negative maximum number of retries, or {@code -1} for unlimited retries
         * @throws IllegalArgumentException if the value is less than {@code -1}
         */
        public void setMaxRetries(int maxRetries) {
            if (maxRetries < -1) {
                throw new IllegalArgumentException("max-retries must be greater than or equal to -1");
            }
            this.maxRetries = maxRetries;
        }

        /**
         * Returns the initial retry delay. Defaults to one second.
         *
         * @return the retry delay
         */
        public Duration getRetryDelay() {
            return retryDelay;
        }

        /**
         * Sets the delay before the first retry of a failed recovery attempt. Subsequent delays are
         * multiplied by {@link #getRetryDelayMultiplier()} and capped at {@link #getMaxRetryDelay()}.
         *
         * @param retryDelay the positive retry delay
         * @throws IllegalArgumentException if the delay is zero or negative
         */
        public void setRetryDelay(Duration retryDelay) {
            Objects.requireNonNull(retryDelay, "retryDelay");
            if (retryDelay.isZero() || retryDelay.isNegative()) {
                throw new IllegalArgumentException("retry-delay must be greater than zero");
            }
            this.retryDelay = retryDelay;
        }

        /**
         * Returns the multiplier applied to the delay after each retry. Defaults to two.
         *
         * @return the retry delay multiplier
         */
        public int getRetryDelayMultiplier() {
            return retryDelayMultiplier;
        }

        /**
         * Sets the multiplier applied to the delay after each retry. One uses a fixed delay.
         *
         * @param retryDelayMultiplier the integer multiplier, at least one
         * @throws IllegalArgumentException if the multiplier is less than one
         */
        public void setRetryDelayMultiplier(int retryDelayMultiplier) {
            if (retryDelayMultiplier < 1) {
                throw new IllegalArgumentException("retry-delay-multiplier must be greater than or equal to one");
            }
            this.retryDelayMultiplier = retryDelayMultiplier;
        }

        /**
         * Returns the maximum delay before a recovery retry. Defaults to sixty seconds.
         *
         * @return the maximum retry delay
         */
        public Duration getMaxRetryDelay() {
            return maxRetryDelay;
        }

        /**
         * Sets the upper bound for every retry delay, including the first retry.
         *
         * @param maxRetryDelay the positive maximum retry delay
         * @throws IllegalArgumentException if the delay is zero or negative
         */
        public void setMaxRetryDelay(Duration maxRetryDelay) {
            Objects.requireNonNull(maxRetryDelay, "maxRetryDelay");
            if (maxRetryDelay.isZero() || maxRetryDelay.isNegative()) {
                throw new IllegalArgumentException("max-retry-delay must be greater than zero");
            }
            this.maxRetryDelay = maxRetryDelay;
        }
    }
}
