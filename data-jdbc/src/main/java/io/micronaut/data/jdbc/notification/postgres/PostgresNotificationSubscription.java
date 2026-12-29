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
package io.micronaut.data.jdbc.notification.postgres;

import io.micronaut.context.BeanContext;
import io.micronaut.context.env.Environment;
import io.micronaut.data.jdbc.notification.ChangeListenerExceptionHandler;
import io.micronaut.data.jdbc.notification.ChangeListenerMethod;
import io.micronaut.data.jdbc.notification.ChangeNotificationQueue;
import io.micronaut.data.jdbc.notification.DefaultChangeEvent;
import io.micronaut.data.jdbc.notification.DeferredChangeEvent;
import io.micronaut.data.jdbc.operations.JdbcRepositoryOperations;
import io.micronaut.data.notification.ChangeEvent;
import io.micronaut.json.JsonMapper;
import org.jspecify.annotations.Nullable;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Manages PostgreSQL notifications for all listener methods assigned to one datasource.
 *
 * <p>A dedicated, non-pooled connection subscribes to each distinct listener channel. Startup opens the
 * connection synchronously, then a single receive thread handles notifications, connection validation, reconnection,
 * and connection cleanup. Each successful reconnection submits an invalidation event for every
 * listener so it can account for changes missed while disconnected. Initial startup does not
 * submit invalidation events.</p>
 *
 * <p>Notifications are routed by channel, schema, and table. The subscription owns one dispatcher
 * per listener to process callbacks sequentially on its own worker. Each dispatcher reuses a lazily
 * resolved listener execution handle across notifications and reconnections. Entity loading uses
 * repository connections independently of the listening connection.</p>
 *
 * <p>Stopping the subscription closes callback admission and signals the receive loop to exit.
 * Shutdown completes after the receiver exits, the listening connection is released, and running
 * callbacks finish. Stopping wakes the retry delay but does not cancel connection setup in progress.</p>
 */
final class PostgresNotificationSubscription {
    private static final Logger LOG = LoggerFactory.getLogger(PostgresNotificationSubscription.class);

    private final String name;
    private final PostgresNotificationConnectionFactory connectionFactory;
    private final JsonMapper mapper;
    private final PostgresNotificationConfiguration configuration;
    private final long initialDelay;
    private final long validationIntervalNanos;
    private final int validationTimeoutSeconds;
    private long lastValidation;
    // Receive-thread cache of the unwrapped listening connection; cleared whenever the connection is closed.
    private @Nullable Connection unwrappedConnection;
    private @Nullable PGConnection postgresConnection;
    private final Map<PostgresChangeListenerDefinition, PostgresChangeNotificationDispatcher> dispatchers = new LinkedHashMap<>();
    private final Map<String, List<Map.Entry<PostgresChangeListenerDefinition, PostgresChangeNotificationDispatcher>>> listenersByChannel;
    private final ExecutorService receiver;
    private final CompletableFuture<Void> received = new CompletableFuture<>();
    private final Object recoveryMonitor = new Object();

    private volatile boolean running = true;
    // Startup owns the connection until receiver submission; the receiver then owns it through cleanup.
    // Shutdown only signals the receiver and never uses the connection.
    @SuppressWarnings("java:S3077")
    private volatile @Nullable Connection connection;

    PostgresNotificationSubscription(String name,
                                     JdbcRepositoryOperations operations,
                                     List<ChangeListenerMethod> methods,
                                     BeanContext context,
                                     JsonMapper mapper,
                                     PostgresNotificationConfiguration configuration,
                                     PostgresNotificationConnectionFactory connectionFactory,
                                     ChangeListenerExceptionHandler exceptionHandler,
                                     Executor listenerExecutor) {
        this.name = name;
        this.mapper = mapper;
        this.configuration = configuration;
        validationIntervalNanos = configuration.getValidationInterval().toNanos();
        validationTimeoutSeconds = (int) ((configuration.getValidationTimeout().toMillis() + 999) / 1000);
        initialDelay = Math.min(configuration.getConnectionRecovery().getRetryDelay().toMillis(), configuration.getConnectionRecovery().getMaxRetryDelay().toMillis());
        this.connectionFactory = connectionFactory;
        PostgresChangeListenerDefinitionFactory definitionFactory = new PostgresChangeListenerDefinitionFactory(operations, context.getBean(Environment.class));
        for (ChangeListenerMethod method : methods) {
            PostgresChangeListenerDefinition definition = definitionFactory.create(method);
            ChangeNotificationQueue notificationQueue = new ChangeNotificationQueue(
                "postgres-notification-listener-" + name + "-" + definition.method().getDescription(true),
                configuration.getQueueCapacity(),
                listenerExecutor);
            PostgresChangeNotificationDispatcher dispatcher = new PostgresChangeNotificationDispatcher(
                name,
                definition,
                context,
                notificationQueue,
                exceptionHandler);
            dispatchers.put(definition, dispatcher);
        }
        listenersByChannel = dispatchers.entrySet().stream().collect(Collectors.groupingBy(
            entry -> entry.getKey().channel(), LinkedHashMap::new, Collectors.toList()));
        receiver = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "postgres-notifications-" + name);
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Opens the initial listening connection and starts notification reception.
     * If startup fails, releases the connection and stops the listener dispatchers.
     *
     * @throws IllegalStateException if the subscription cannot be started
     */
    void start() {
        start(() -> true);
    }

    /**
     * Opens the connection before claiming permission to start reception.
     * A rejected claim releases the connection without starting the receiver.
     *
     * @param claimReception claims the subscription for reception after LISTEN succeeds
     * @return whether reception was started
     */
    boolean start(BooleanSupplier claimReception) {
        try {
            connection = connect();
            if (!claimReception.getAsBoolean()) {
                cleanupUnstarted();
                return false;
            }
            LOG.trace("Starting PostgreSQL notification subscription with [{}] listener methods for datasource [{}]",
                dispatchers.size(), name);
            receiver.execute(this::receive);
            return true;
        } catch (Exception e) {
            cleanupUnstarted();
            throw new IllegalStateException("Cannot start PostgreSQL notifications for datasource [" + name + "]", e);
        }
    }

    private void cleanupUnstarted() {
        running = false;
        closeConnection(false);
        receiver.shutdown();
        received.complete(null);
        dispatchers.values().forEach(PostgresChangeNotificationDispatcher::stop);
    }

    /**
     * Opens an autocommit connection and subscribes to each distinct listener channel.
     *
     * @return the connection retained for notification reception
     * @throws SQLException if a connection cannot be obtained or configured
     */
    private Connection connect() throws SQLException {
        Connection candidate = connectionFactory.openConnection(name);
        try {
            candidate.setAutoCommit(true);
            listen(candidate);
            lastValidation = System.nanoTime();
            return candidate;
        } catch (Exception e) {
            try {
                clearAndClose(candidate);
            } catch (SQLException | RuntimeException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    /**
     * Subscribes the connection to each distinct listener channel.
     *
     * @param connection the listening connection
     * @throws SQLException if a channel subscription fails
     */
    @SuppressWarnings("java:S2077")
    // LISTEN requires an identifier, which JDBC cannot bind; escapeIdentifier quotes it safely.
    private void listen(Connection connection) throws SQLException {
        PGConnection postgresConnection = connection.unwrap(PGConnection.class);
        for (String channel : listenersByChannel.keySet()) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("LISTEN " + postgresConnection.escapeIdentifier(channel));
                LOG.trace("Subscribed to PostgreSQL notification channel [{}] for datasource [{}]", channel, name);
            }
        }
    }

    /**
     * Receives and routes notifications until stopped, reconnecting after failures with the configured backoff.
     * Stops reception and queues final termination for every listener if the recovery retry limit is exhausted.
     * Submits invalidation events after reconnection and before reception resumes.
     * Unexpected receiver failures also queue final termination when shutdown has not started.
     * Releases the connection and completes the reception stage when the loop exits.
     * Unexpected receiver failures complete that stage exceptionally; runtime exceptions and errors also
     * propagate to the executor.
     */
    private void receive() {
        Throwable failure = null;
        try {
            receiveLoop();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (markReceiverFailed()) {
                failure = e;
                notifyListenersOfTermination(e);
                LOG.error("PostgreSQL notification receiver for datasource [{}] terminated unexpectedly", name, e);
            }
        } catch (RuntimeException | Error e) {
            failure = e;
            if (markReceiverFailed()) {
                notifyListenersOfTermination(e);
            }
            LOG.error("PostgreSQL notification receiver for datasource [{}] terminated unexpectedly", name, e);
            throw e;
        } finally {
            finishReception(failure);
        }
    }

    /** Claims an unexpected receiver exit unless shutdown already stopped the subscription. */
    private boolean markReceiverFailed() {
        synchronized (recoveryMonitor) {
            if (!running) {
                return false;
            }
            running = false;
            return true;
        }
    }

    /** Attempts final termination delivery to each listener. */
    @SuppressWarnings("FutureReturnValueIgnored") // Cleanup is asynchronous; shutdown awaits it separately.
    private void notifyListenersOfTermination(Throwable failure) {
        for (PostgresChangeNotificationDispatcher dispatcher : dispatchers.values()) {
            try {
                dispatcher.terminate();
            } catch (RuntimeException deliveryFailure) {
                suppressAdditionalFailure(failure, deliveryFailure);
                try {
                    dispatcher.stop();
                } catch (RuntimeException cleanupFailure) {
                    suppressAdditionalFailure(failure, cleanupFailure);
                }
            }
        }
    }

    /**
     * Releases the connection and completes reception after stopping the executor, even if cleanup fails.
     * An original receiver failure remains the primary failure if cleanup also fails.
     *
     * @param failure the unexpected receiver failure, or {@code null} for normal termination
     */
    private void finishReception(@Nullable Throwable failure) {
        running = false;
        try {
            closeConnection(false);
        } catch (RuntimeException | Error cleanupFailure) {
            if (failure == null) {
                failure = cleanupFailure;
                throw cleanupFailure;
            }
            suppressAdditionalFailure(failure, cleanupFailure);
        } finally {
            try {
                receiver.shutdown();
            } finally {
                if (failure == null) {
                    received.complete(null);
                } else {
                    received.completeExceptionally(failure);
                }
                LOG.trace("PostgreSQL notification receiver stopped for datasource [{}]", name);
            }
        }
    }

    @SuppressWarnings("ReferenceEquality") // Throwable rejects self-suppression, so identity is required.
    private static void suppressAdditionalFailure(Throwable failure, Throwable additionalFailure) {
        if (failure != additionalFailure) {
            failure.addSuppressed(additionalFailure);
        }
    }

    /**
     * Polls the active connection and retries SQL failures until stopped or retries are exhausted.
     * A reconnected session remains in recovery until its first successful scheduled validation.
     * Listeners are invalidated immediately after reconnecting, before validation or polling.
     *
     * @throws InterruptedException if interrupted while waiting to reconnect
     */
    private void receiveLoop() throws InterruptedException {
        long delay = initialDelay;
        int retryCount = 0;
        boolean recovering = false;
        while (running) {
            try {
                Connection active = connection;
                if (active == null) {
                    active = connect();
                    connection = active;
                    invalidateAfterReconnection();
                }
                if (validateConnection(active) && recovering) {
                    recovering = false;
                    retryCount = 0;
                    delay = initialDelay;
                }
                receiveNotifications(postgresConnection(active));
            } catch (SQLException e) {
                closeConnection(true);
                if (!running) {
                    break;
                }
                if (recovering && configuration.getConnectionRecovery().getMaxRetries() >= 0
                    && retryCount++ >= configuration.getConnectionRecovery().getMaxRetries()) {
                    LOG.error("PostgreSQL notification recovery exhausted [{}] retries for datasource [{}]; notifications remain unavailable",
                        configuration.getConnectionRecovery().getMaxRetries(), name, e);
                    dispatchers.values().forEach(PostgresChangeNotificationDispatcher::terminate);
                    break;
                }
                recovering = true;
                LOG.warn("PostgreSQL notification connection for datasource [{}] failed; reconnecting in {} ms", name, delay, e);
                awaitReconnect(delay);
                delay = Math.min(delay * configuration.getConnectionRecovery().getRetryDelayMultiplier(), configuration.getConnectionRecovery().getMaxRetryDelay().toMillis());
            }
        }
    }

    /**
     * Returns the PostgreSQL view of the listening connection, unwrapped once per connection
     * rather than on every poll. Used only by the receive thread.
     *
     * @param active the listening connection
     * @return the unwrapped connection
     * @throws SQLException if the connection cannot be unwrapped
     */
    private PGConnection postgresConnection(Connection active) throws SQLException {
        PGConnection unwrapped = postgresConnection;
        if (unwrapped == null || unwrappedConnection != active) {
            unwrapped = active.unwrap(PGConnection.class);
            postgresConnection = unwrapped;
            unwrappedConnection = active;
        }
        return unwrapped;
    }

    /**
     * Submits invalidations only while running, after LISTEN has committed.
     */
    private void invalidateAfterReconnection() {
        if (running) {
            LOG.debug("Reconnected PostgreSQL notifications for datasource [{}]; submitting invalidation for [{}] listener methods",
                name, dispatchers.size());
            dispatchers.values().forEach(PostgresChangeNotificationDispatcher::invalidate);
        }
    }

    /**
     * Checks the connection with a round trip on the receive thread. Empty notification polls
     * cannot distinguish an idle connection from a silently broken one. Validation failures
     * enter the same recovery path as polling failures.
     *
     * @param active the listening connection
     * @return whether a scheduled connection check succeeded
     * @throws SQLException if the connection check fails
     */
    private boolean validateConnection(Connection active) throws SQLException {
        if (running && System.nanoTime() - lastValidation >= validationIntervalNanos) {
            if (!active.isValid(validationTimeoutSeconds)) {
                throw new SQLException("PostgreSQL notification connection validation failed for datasource [" + name + "]");
            }
            lastValidation = System.nanoTime();
            return true;
        }
        return false;
    }

    /**
     * Polls and dispatches one batch of notifications, stopping dispatch when shutdown is requested.
     *
     * @param active the PostgreSQL view of the listening connection
     * @throws SQLException if polling fails
     */
    private void receiveNotifications(PGConnection active) throws SQLException {
        if (!running) {
            return;
        }
        // Read on every poll: the configured timeout can change while the subscription runs.
        PGNotification[] notifications = active.getNotifications((int) configuration.getPollTimeout().toMillis());
        if (notifications == null) {
            return;
        }
        for (PGNotification notification : notifications) {
            if (!running) {
                return;
            }
            dispatch(notification);
        }
    }

    /**
     * Waits before reconnecting. Shutdown wakes this wait through the recovery monitor.
     *
     * @param delay the delay in milliseconds
     * @throws InterruptedException if the receive thread is interrupted
     */
    private void awaitReconnect(long delay) throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(delay);
        long deadline = System.nanoTime() + remaining;
        synchronized (recoveryMonitor) {
            while (running && remaining > 0) {
                TimeUnit.NANOSECONDS.timedWait(recoveryMonitor, remaining);
                remaining = deadline - System.nanoTime();
            }
        }
    }

    /**
     * Decodes a notification and submits events for listeners matching its channel and table identity.
     * Malformed payloads submit invalidation events for listeners on the channel; key mismatches submit
     * an invalidation event for the affected listener.
     * Insert and update events defer entity loading to callback execution.
     *
     * @param notification the notification received from the listening connection
     */
    private void dispatch(PGNotification notification) {
        List<Map.Entry<PostgresChangeListenerDefinition, PostgresChangeNotificationDispatcher>> targets =
            listenersByChannel.getOrDefault(notification.getName(), List.of());
        if (targets.isEmpty()) {
            return;
        }
        PostgresNotificationPayload payload;
        try {
            payload = PostgresNotificationPayload.decode(mapper, notification.getName(), notification.getParameter());
        } catch (IOException | RuntimeException e) {
            LOG.warn("Invalid PostgreSQL notification on channel [{}] for datasource [{}]; submitting invalidation",
                notification.getName(), name, e);
            targets.forEach(entry -> entry.getValue().invalidate());
            return;
        }
        for (Map.Entry<PostgresChangeListenerDefinition, PostgresChangeNotificationDispatcher> target : targets) {
            dispatch(target.getKey(), target.getValue(), payload);
        }
    }

    /**
     * Validates the table identity and key columns before submitting an event to one listener.
     * Entity loading for inserts and updates is deferred to callback execution.
     *
     * @param listener   the listener definition
     * @param dispatcher the listener dispatcher
     * @param payload    the decoded notification
     */
    private void dispatch(PostgresChangeListenerDefinition listener,
                          PostgresChangeNotificationDispatcher dispatcher,
                          PostgresNotificationPayload payload) {
        PostgresChangeEventMetadata metadata = payload.metadata();
        if (!listener.matches(metadata.schema(), metadata.table())) {
            return;
        }
        if ((!metadata.oldKeys().isEmpty() && !listener.loader().columns().equals(metadata.oldKeys().keySet()))
            || (!metadata.newKeys().isEmpty() && !listener.loader().columns().equals(metadata.newKeys().keySet()))) {
            LOG.warn("PostgreSQL notification key columns do not match for datasource [{}], channel [{}], and table [{}].[{}]; "
                    + "expected [{}], received old [{}] and new [{}]; submitting invalidation",
                name, listener.channel(), metadata.schema(), metadata.table(), listener.loader().columns(),
                metadata.oldKeys().keySet(), metadata.newKeys().keySet());
            dispatcher.invalidate();
            return;
        }
        ChangeEvent<?> event = switch (payload.operation()) {
            case INSERT, UPDATE -> new DeferredChangeEvent<>(payload.operation(), metadata,
                () -> listener.loader().reload(metadata.newKeys()));
            case DELETE, INVALIDATE ->
                new DefaultChangeEvent<>(payload.operation(), null, metadata);
            case TERMINATED ->
                throw new IllegalArgumentException("PostgreSQL notification payloads do not support TERMINATED");
        };
        dispatcher.submitDispatch(event);
    }

    /**
     * Requests reception to stop and wakes any pending reconnect delay without blocking the caller.
     * Dispatchers stop admitting callbacks; callbacks already running may finish. Connection setup
     * in progress must return or fail before the receiver can finish shutdown.
     *
     * @return a future completed when reception, connection cleanup, and listener dispatch have finished
     */
    CompletableFuture<Void> stop() {
        boolean wasRunning;
        synchronized (recoveryMonitor) {
            wasRunning = running;
            running = false;
            recoveryMonitor.notifyAll();
        }
        if (wasRunning) {
            LOG.trace("Stopping PostgreSQL notification subscription for datasource [{}]", name);
        }
        CompletableFuture<Void> callbacks = CompletableFuture.allOf(dispatchers.values().stream()
            .map(PostgresChangeNotificationDispatcher::stop).toArray(CompletableFuture[]::new));
        return CompletableFuture.allOf(received, callbacks);
    }

    /**
     * Counts unfinished reception as one task and adds running listener callbacks.
     *
     * @return the number of outstanding tasks
     */
    long pendingTasks() {
        return (received.isDone() ? 0 : 1) + dispatchers.values().stream().mapToLong(PostgresChangeNotificationDispatcher::pendingTasks).sum();
    }

    /**
     * Clears the active connection reference and attempts to release the listening connection.
     * Failed receive connections are aborted without issuing further SQL. Normal shutdown removes
     * subscriptions before closing the connection.
     *
     * @param failed whether reception failed and the connection must be discarded
     */
    private void closeConnection(boolean failed) {
        Connection old = connection;
        connection = null;
        // Do not keep a closed connection reachable through the unwrap cache.
        unwrappedConnection = null;
        postgresConnection = null;
        if (old != null) {
            try {
                if (failed) {
                    abortAndClose(old);
                } else {
                    clearAndClose(old);
                }
                LOG.trace("Closed PostgreSQL notification connection for datasource [{}]", name);
            } catch (SQLException | RuntimeException e) {
                if (running) {
                    LOG.debug("Unable to close PostgreSQL notification connection for datasource [{}] during recovery", name, e);
                } else {
                    LOG.warn("Unable to close PostgreSQL notification connection for datasource [{}] while stopping reception", name, e);
                }
            }
        }
    }

    /**
     * Discards a failed receive connection without attempting UNLISTEN on an unreliable connection.
     * Terminating the physical connection removes its subscriptions. Closing is attempted even if abort fails.
     *
     * @param old the failed connection
     * @throws SQLException if aborting or closing the connection fails
     */
    private static void abortAndClose(Connection old) throws SQLException {
        try (old) {
            old.abort(Runnable::run);
        }
    }

    /**
     * Removes all channel subscriptions before closing the physical connection.
     * If cleanup fails, attempts to abort the connection before closing it.
     * Closing is attempted even if cleanup or abort fails.
     *
     * @param old the connection to release
     * @throws SQLException if removing subscriptions or closing the connection fails
     */
    private static void clearAndClose(Connection old) throws SQLException {
        try (old) {
            clearSubscriptions(old);
        }
    }

    /**
     * Removes subscriptions or aborts the connection before propagating a cleanup failure.
     *
     * @param connection the listening connection
     * @throws SQLException if subscription cleanup fails
     */
    private static void clearSubscriptions(Connection connection) throws SQLException {
        try {
            unlisten(connection);
        } catch (Exception e) {
            abortConnection(connection, e);
            throw e;
        }
    }

    /**
     * Executes {@code UNLISTEN *} on an open connection with a five-second query timeout.
     *
     * @param connection the listening connection
     * @throws SQLException if inspecting the connection or executing UNLISTEN fails
     */
    private static void unlisten(Connection connection) throws SQLException {
        if (!connection.isClosed()) {
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(5);
                statement.execute("UNLISTEN *");
            }
        }
    }

    /**
     * Attempts synchronous connection abort, attaching any failure to the original cleanup exception.
     *
     * <p>If {@code UNLISTEN} fails, normal cleanup may not have removed the channel subscriptions.
     * Aborting attempts to terminate the physical connection before the final close attempt.
     * The direct executor runs the driver's abort task on the cleanup thread.</p>
     *
     * @param connection     the connection to abort
     * @param cleanupFailure the original cleanup exception
     */
    private static void abortConnection(Connection connection, Exception cleanupFailure) {
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException abortFailure) {
            cleanupFailure.addSuppressed(abortFailure);
        }
    }

}
