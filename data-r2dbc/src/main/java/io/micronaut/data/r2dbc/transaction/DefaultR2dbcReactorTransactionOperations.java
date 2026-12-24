/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.r2dbc.transaction;

import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.order.OrderUtil;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.ConnectionSynchronization;
import io.micronaut.data.connection.reactive.DefaultReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactiveConnectionSynchronization;
import io.micronaut.data.r2dbc.connection.DefaultR2dbcReactorConnectionOperations;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.reactive.ReactiveTransactionStatus;
import io.micronaut.transaction.support.AbstractReactorTransactionOperations;
import io.micronaut.transaction.support.ReactiveTransactionExecutionListener;
import io.micronaut.transaction.support.TransactionUtil;
import io.r2dbc.spi.Connection;
import io.r2dbc.spi.ConnectionFactory;
import io.r2dbc.spi.IsolationLevel;
import io.r2dbc.spi.Option;
import io.r2dbc.spi.R2dbcException;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.context.ContextView;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Defines an implementation of Micronaut Data's core interfaces for R2DBC.
 *
 * @author graemerocher
 * @author Denis Stepanov
 * @since 1.0.0
 */
@EachBean(ConnectionFactory.class)
@Internal
final class DefaultR2dbcReactorTransactionOperations extends AbstractReactorTransactionOperations<Connection> implements R2dbcReactorTransactionOperations {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultR2dbcReactorTransactionOperations.class);
    /**
     * Only read-only: Oracle R2DBC rejects a definition with both an isolation level and read-only, and the
     * isolation level is set on the connection before the transaction begins.
     */
    private static final io.r2dbc.spi.TransactionDefinition READ_ONLY_TRANSACTION = new io.r2dbc.spi.TransactionDefinition() {
        @Override
        public <T> @Nullable T getAttribute(Option<T> option) {
            return io.r2dbc.spi.TransactionDefinition.READ_ONLY.equals(option) ? option.cast(Boolean.TRUE) : null;
        }
    };
    // For tests: invoked when the claim of a transaction is released, before its completion is signalled
    final AtomicReference<Consumer<DefaultReactiveTransactionStatus<Connection>>> claimReleasedHook = new AtomicReference<>();
    private final String dataSourceName;
    private final List<ReactiveTransactionExecutionListener<Connection>> transactionExecutionListeners;
    private final boolean hasTransactionBoundListener;
    // The statuses given to the transaction-bound listeners of the transactions that haven't completed yet, by connection status of the transaction
    private final Map<ConnectionStatus<Connection>, TransactionBoundConnectionStatus> listenerConnectionStatuses = new ConcurrentHashMap<>();
    // The transactions that haven't completed yet, by connection: a connection runs one transaction at a time
    private final Map<Connection, TransactionClaim> transactionClaims = new ConcurrentHashMap<>();
    private final DefaultR2dbcReactorConnectionOperations connectionOperations;

    @Inject
    DefaultR2dbcReactorTransactionOperations(@Parameter String dataSourceName,
                                             @Parameter DefaultR2dbcReactorConnectionOperations connectionOperations,
                                             List<ReactiveTransactionExecutionListener<Connection>> transactionExecutionListeners) {
        super(connectionOperations);
        this.connectionOperations = connectionOperations;
        this.dataSourceName = dataSourceName;
        this.transactionExecutionListeners = new ArrayList<>(transactionExecutionListeners);
        OrderUtil.sort(this.transactionExecutionListeners);
        this.hasTransactionBoundListener = this.transactionExecutionListeners.stream().anyMatch(TransactionBoundExecutionListener.class::isInstance);
    }

    DefaultR2dbcReactorTransactionOperations(@Parameter String dataSourceName,
                                             @Parameter DefaultR2dbcReactorConnectionOperations connectionOperations) {
        this(dataSourceName, connectionOperations, Collections.emptyList());
    }

    @Override
    protected Publisher<Void> beginTransaction(ConnectionStatus<Connection> connectionStatus, TransactionDefinition definition) {
        Connection connection = connectionStatus.getConnection();
        if (LOG.isDebugEnabled()) {
            LOG.debug("Transaction begin for R2DBC connection: {} and configuration {}.", connection, dataSourceName);
        }
        Duration timeout = definition.getTimeout().orElse(null);
        IsolationLevel isolationLevel = getIsolationLevel(definition);
        if (timeout == null && isolationLevel == null && transactionExecutionListeners.isEmpty()) {
            // The common path: nothing precedes or follows the begin
            // Deferred: a driver that throws instead of returning a failed publisher still fails the transaction
            return Flux.defer(() -> begin(connection, definition));
        }
        Flux<Void> result = null;
        if (timeout != null) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Setting statement timeout ({}) for transaction: {} for dataSource: {}", timeout, definition.getName(), dataSourceName);
            }
            result = then(result, Flux.defer(() -> connection.setStatementTimeout(timeout)));
        }
        if (isolationLevel != null) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Setting Isolation Level ({}) for transaction: {} for dataSource: {}", isolationLevel, definition.getName(), dataSourceName);
            }
            result = then(result, Flux.defer(() -> connection.setTransactionIsolationLevel(isolationLevel)));
        }
        // Only the listeners whose synchronizations belong to the transaction get the status bound to the transaction:
        // the synchronizations of the other listeners keep the lifecycle of the connection
        TransactionBoundConnectionStatus transactionBoundStatus = null;
        if (hasTransactionBoundListener) {
            transactionBoundStatus = new TransactionBoundConnectionStatus(connectionStatus);
            listenerConnectionStatuses.put(connectionStatus, transactionBoundStatus);
        }
        for (ReactiveTransactionExecutionListener<Connection> transactionExecutionListener : transactionExecutionListeners) {
            ConnectionStatus<Connection> listenerStatus = listenerStatus(transactionExecutionListener, connectionStatus, transactionBoundStatus);
            result = then(result, Flux.defer(() -> transactionExecutionListener.beforeBegin(listenerStatus, definition)));
        }
        // Deferred: some drivers (e.g. Oracle R2DBC) read the isolation level when beginTransaction is called
        result = then(result, Flux.defer(() -> begin(connection, definition)));
        for (ReactiveTransactionExecutionListener<Connection> transactionExecutionListener : transactionExecutionListeners) {
            ConnectionStatus<Connection> listenerStatus = listenerStatus(transactionExecutionListener, connectionStatus, transactionBoundStatus);
            result = result.thenMany(Flux.defer(() -> transactionExecutionListener.afterBegin(listenerStatus, definition)));
        }
        return result;
    }

    private static Flux<Void> then(@Nullable Flux<Void> previous, Flux<Void> next) {
        return previous == null ? next : previous.thenMany(next);
    }

    private static ConnectionStatus<Connection> listenerStatus(ReactiveTransactionExecutionListener<Connection> listener,
                                                               ConnectionStatus<Connection> connectionStatus,
                                                               @Nullable TransactionBoundConnectionStatus transactionBoundStatus) {
        return transactionBoundStatus != null && listener instanceof TransactionBoundExecutionListener ? transactionBoundStatus : connectionStatus;
    }

    /**
     * A transaction on the connection of an outer scope isn't completed by the connection when it is cancelled:
     * it is completed when its publisher is cancelled, as a transaction on its own connection is, so that the
     * synchronizations bound to it run and it is no longer tracked. The next scopes of the outer scope that use the
     * connection start, and the connection is closed (returned to the pool), only once that completion is done.
     */
    @Override
    protected <R> Flux<R> executeTransactionFlux(DefaultReactiveTransactionStatus<Connection> txStatus, TransactionalCallback<Connection, R> handler) {
        Connection connection = txStatus.getConnectionStatus().getConnection();
        return Flux.deferContextual(contextView -> {
            track(connection, txStatus);
            Flux<R> transaction = super.executeTransactionFlux(txStatus, handler);
            return txStatus.getConnectionStatus().isNew()
                ? transaction
                : transaction.doOnCancel(() -> completeCancelled(txStatus, connectionOwner(txStatus, contextView)));
        });
    }

    @Override
    protected <R> Mono<R> executeTransactionMono(DefaultReactiveTransactionStatus<Connection> txStatus, Function<ReactiveTransactionStatus<Connection>, Mono<R>> handler) {
        Connection connection = txStatus.getConnectionStatus().getConnection();
        return Mono.deferContextual(contextView -> {
            track(connection, txStatus);
            Mono<R> transaction = super.executeTransactionMono(txStatus, handler);
            return txStatus.getConnectionStatus().isNew()
                ? transaction
                : transaction.doOnCancel(() -> completeCancelled(txStatus, connectionOwner(txStatus, contextView)));
        });
    }

    /**
     * Tracks a transaction, unless another transaction is open on the connection. A claim of a completed transaction
     * that is still registered doesn't shadow the new one.
     *
     * @param connection The connection
     * @param txStatus   The transaction status
     */
    private void track(Connection connection, DefaultReactiveTransactionStatus<Connection> txStatus) {
        transactionClaims.compute(connection, (key, existing) ->
            existing == null || existing.txStatus.isCompleted() ? new TransactionClaim(txStatus) : existing);
    }

    /**
     * Releases the claim of a completed transaction, before its completion is signalled: the next transaction on the
     * connection may begin as soon as it is.
     *
     * @param connectionStatus The connection status of the transaction
     */
    private void releaseClaim(ConnectionStatus<Connection> connectionStatus) {
        TransactionClaim claim = claimOf(connectionStatus);
        if (claim == null) {
            return;
        }
        // Completed before the claim is released: a cancellation that finds no claim finds the transaction completed
        markCompleted(claim.txStatus);
        if (transactionClaims.remove(connectionStatus.getConnection(), claim)) {
            Consumer<DefaultReactiveTransactionStatus<Connection>> hook = claimReleasedHook.get();
            if (hook != null) {
                hook.accept(claim.txStatus);
            }
            claim.completed.tryEmitEmpty();
        }
    }

    private @Nullable TransactionClaim claimOf(ConnectionStatus<Connection> connectionStatus) {
        TransactionClaim claim = transactionClaims.get(connectionStatus.getConnection());
        return claim != null && claim.txStatus.getConnectionStatus() == connectionStatus ? claim : null;
    }

    private @Nullable DefaultReactiveConnectionStatus<Connection> connectionOwner(DefaultReactiveTransactionStatus<Connection> txStatus, ContextView contextView) {
        ConnectionStatus<Connection> owner = connectionOperations.findConnectionStatus(contextView).orElse(null);
        if (owner instanceof DefaultReactiveConnectionStatus<Connection> reactiveStatus) {
            // The status of a scope that reuses the connection leads to the status that opened it
            DefaultReactiveConnectionStatus<Connection> reactiveOwner = reactiveStatus.getOpeningStatus();
            if (reactiveOwner.isNew() && reactiveOwner.getConnection() == txStatus.getConnectionStatus().getConnection()) {
                return reactiveOwner;
            }
        }
        return null;
    }

    /**
     * Completes a cancelled transaction on the connection of an outer scope. The scope that owns the connection
     * reuses it in the next scopes, and closes it, only after the completion.
     *
     * @param txStatus The transaction status
     * @param owner    The connection status of the scope that owns the connection
     */
    private void completeCancelled(DefaultReactiveTransactionStatus<Connection> txStatus, @Nullable DefaultReactiveConnectionStatus<Connection> owner) {
        // There is no subscriber left to signal a failure to
        Mono<Void> completion = Mono.from(doCancel(txStatus))
            .onErrorResume(failure -> {
                if (LOG.isWarnEnabled()) {
                    LOG.warn("Failed to complete the cancelled transaction for R2DBC connection: {} and configuration {}.",
                        txStatus.getConnectionStatus().getConnection(), dataSourceName, failure);
                }
                return Mono.empty();
            });
        if (owner == null) {
            completion.subscribe();
        } else {
            owner.addCompletingScope(completion);
        }
    }

    /**
     * Completes a cancelled transaction, unless its commit or rollback was already started: one of the completion,
     * the failure and the cancellation of the transaction claims its commit or rollback. A cancellation that comes
     * second waits for the commit or rollback in flight.
     *
     * @param status The transaction status
     * @return The publisher
     */
    @Override
    protected Publisher<Void> doCancel(DefaultReactiveTransactionStatus<Connection> status) {
        return Mono.defer(() -> {
            TransactionClaim claim = claimOf(status.getConnectionStatus());
            if (claim == null || claim.txStatus != status) {
                // Completed, or not tracked
                return status.isCompleted() ? Mono.<Void>empty() : Mono.from(super.doCancel(status));
            }
            if (!claim.state.compareAndSet(ClaimState.OPEN, ClaimState.CLAIMED)) {
                return claim.completion();
            }
            return Mono.from(super.doCancel(status)).contextWrite(context -> context.put(claim, Boolean.TRUE));
        });
    }

    /**
     * Runs the commit or the rollback of a transaction if this terminal operation claims it, or belongs to the one that
     * did. The operation runs to its end, also when its subscriber cancels: the synchronizations of the transaction run,
     * and a cancellation that comes second waits for it.
     *
     * @param connectionStatus The connection status of the transaction
     * @param operation        The commit or rollback, followed by the synchronizations of the transaction
     * @param rollback         Whether it is a rollback
     * @return The publisher
     */
    private Mono<Void> claimed(ConnectionStatus<Connection> connectionStatus, Mono<Void> operation, boolean rollback) {
        return Mono.deferContextual(contextView -> {
            TransactionClaim claim = claimOf(connectionStatus);
            if (claim == null || contextView.hasKey(claim)) {
                return operation;
            }
            if (claim.state.compareAndSet(ClaimState.OPEN, ClaimState.CLAIMED)
                || rollback && claim.state.compareAndSet(ClaimState.PRIORITY_ROLLBACK, ClaimState.CLAIMED)) {
                // The scopes the synchronizations start on the connection don't wait for this completion
                Mono<Void> result = operation
                    .contextWrite(context -> context.putAll(contextView).put(DefaultReactiveConnectionStatus.COMPLETING_SCOPE, Boolean.TRUE))
                    .cache();
                result.subscribe(null, failure -> {
                    // Signalled to the subscriber of the result
                });
                return result;
            }
            // Another terminal operation completes the transaction
            return claim.completion();
        });
    }

    /**
     * Begins a read-only transaction with the read-only attribute: Oracle R2DBC runs {@code SET TRANSACTION READ ONLY},
     * R2DBC PostgreSQL {@code BEGIN READ ONLY} and r2dbc-mysql and r2dbc-mariadb {@code START TRANSACTION READ ONLY}.
     * Drivers without read-only transactions, such as r2dbc-mssql and r2dbc-h2, ignore the attribute.
     */
    private Publisher<Void> begin(Connection connection, TransactionDefinition definition) {
        if (definition.isReadOnly().orElse(false)) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Beginning a read-only transaction: {} for dataSource: {}", definition.getName(), dataSourceName);
            }
            return connection.beginTransaction(READ_ONLY_TRANSACTION);
        }
        return connection.beginTransaction();
    }

    @Override
    protected Publisher<Void> commitTransaction(ConnectionStatus<Connection> connectionStatus, TransactionDefinition transactionDefinition) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Committing transaction for R2DBC connection: {} and configuration {}.", connectionStatus.getConnection(), dataSourceName);
        }
        // Deferred: a driver that throws instead of returning a failed publisher still completes the transaction
        return claimed(connectionStatus,
            completeTransaction(connectionStatus, Mono.defer(() -> Mono.from(connectionStatus.getConnection().commitTransaction())), true), false);
    }

    @Override
    protected Publisher<Void> rollbackTransaction(ConnectionStatus<Connection> connectionStatus, TransactionDefinition transactionDefinition) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("Rolling back transaction for R2DBC connection: {} and configuration {}.", connectionStatus.getConnection(), dataSourceName);
        }
        // Deferred: a driver that throws instead of returning a failed publisher still completes the transaction
        return claimed(connectionStatus,
            completeTransaction(connectionStatus, Mono.defer(() -> Mono.from(connectionStatus.getConnection().rollbackTransaction())), false), true);
    }

    /**
     * Runs the synchronizations the listeners registered for the transaction once it is committed or rolled back.
     *
     * @param connectionStatus The connection status of the transaction
     * @param completion       The commit or the rollback
     * @param commit           Whether it is the commit
     * @return The publisher
     */
    private Mono<Void> completeTransaction(ConnectionStatus<Connection> connectionStatus, Mono<Void> completion, boolean commit) {
        Connection connection = connectionStatus.getConnection();
        Mono<Void> afterCompletion = Mono.defer(() -> {
            TransactionBoundConnectionStatus transactionBoundStatus = listenerConnectionStatuses.remove(connectionStatus);
            return transactionBoundStatus == null ? Mono.empty() : transactionBoundStatus.complete();
        })
            .doOnTerminate(() -> releaseClaim(connectionStatus))
            .doOnCancel(() -> releaseClaim(connectionStatus));
        return completion
            .onErrorResume(failure -> {
                if (commit && isOraclePriorityRollback(connection, failure)) {
                    // The transaction is rolled back next: the session accepts other statements only after the rollback
                    TransactionClaim claim = claimOf(connectionStatus);
                    if (claim != null) {
                        claim.state.compareAndSet(ClaimState.CLAIMED, ClaimState.PRIORITY_ROLLBACK);
                    }
                    return Mono.error(failure);
                }
                return afterCompletion
                    .onErrorResume(synchronizationFailure -> {
                        failure.addSuppressed(synchronizationFailure);
                        return Mono.empty();
                    })
                    .then(Mono.error(failure));
            })
            .then(afterCompletion);
    }

    @Override
    protected boolean isOracleTransactionPriorityRollback(DefaultReactiveTransactionStatus<Connection> status, Throwable throwable) {
        return isOraclePriorityRollback(status.getConnectionStatus().getConnection(), throwable);
    }

    static boolean isOraclePriorityRollback(Connection connection, Throwable throwable) {
        boolean priorityRollback = TransactionUtil.isOraclePriorityRollback(throwable)
            || isR2dbcPriorityRollback(throwable);
        if (!priorityRollback) {
            return false;
        }
        String productName = connection.getMetadata().getDatabaseProductName();
        return productName != null && "ORACLE".equalsIgnoreCase(productName);
    }

    private static boolean isR2dbcPriorityRollback(Throwable throwable) {
        Throwable current = throwable;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        while (current != null && visited.add(current)) {
            if (current instanceof R2dbcException r2dbcException
                && TransactionUtil.isOraclePriorityRollback(r2dbcException.getErrorCode(), r2dbcException.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    @Nullable
    private IsolationLevel getIsolationLevel(TransactionDefinition definition) {
        return definition.getIsolationLevel().map(isolation -> switch (isolation) {
            case READ_COMMITTED -> IsolationLevel.READ_COMMITTED;
            case READ_UNCOMMITTED -> IsolationLevel.READ_UNCOMMITTED;
            case REPEATABLE_READ -> IsolationLevel.REPEATABLE_READ;
            case SERIALIZABLE -> IsolationLevel.SERIALIZABLE;
            default -> null;
        }).orElse(null);
    }

    @Override
    public <T> Publisher<T> withTransaction(ReactiveTransactionStatus<Connection> status,
                                            TransactionDefinition definition,
                                            TransactionalCallback<Connection, T> handler) {
        return withTransactionFlux(status, definition, handler);
    }

    /**
     * The state of the commit or rollback of a transaction.
     */
    private enum ClaimState {
        /**
         * Neither committed nor rolled back.
         */
        OPEN,
        /**
         * A commit or rollback was started.
         */
        CLAIMED,
        /**
         * The commit failed with an Oracle priority rollback: the rollback that follows belongs to it.
         */
        PRIORITY_ROLLBACK
    }

    /**
     * The claim of the commit or rollback of a transaction by its completion, its failure or its cancellation.
     */
    private static final class TransactionClaim {

        private final DefaultReactiveTransactionStatus<Connection> txStatus;
        private final AtomicReference<ClaimState> state = new AtomicReference<>(ClaimState.OPEN);
        private final Sinks.Empty<Void> completed = Sinks.empty();

        private TransactionClaim(DefaultReactiveTransactionStatus<Connection> txStatus) {
            this.txStatus = txStatus;
        }

        private Mono<Void> completion() {
            return completed.asMono();
        }
    }

    /**
     * The connection status given to the {@link ReactiveTransactionExecutionListener}s: their synchronizations are
     * run when the transaction is committed or rolled back, also when the connection is used by an outer scope.
     */
    private static final class TransactionBoundConnectionStatus implements ReactiveConnectionStatus<Connection> {

        private final ConnectionStatus<Connection> connectionStatus;
        private final List<ReactiveConnectionSynchronization> synchronizations = new CopyOnWriteArrayList<>();

        private TransactionBoundConnectionStatus(ConnectionStatus<Connection> connectionStatus) {
            this.connectionStatus = connectionStatus;
        }

        @Override
        public boolean isNew() {
            return connectionStatus.isNew();
        }

        @Override
        public Connection getConnection() {
            return connectionStatus.getConnection();
        }

        @Override
        public ConnectionDefinition getDefinition() {
            return connectionStatus.getDefinition();
        }

        @Override
        public void registerSynchronization(ConnectionSynchronization synchronization) {
            synchronizations.add(new ReactiveConnectionSynchronization() {
                @Override
                public Publisher<Void> onComplete() {
                    return Mono.fromRunnable(synchronization::executionComplete);
                }
            });
        }

        @Override
        public void registerReactiveSynchronization(ReactiveConnectionSynchronization synchronization) {
            synchronizations.add(synchronization);
        }

        @Override
        public <V> V propagate(PropagatedContext propagatedContext, Supplier<V> supplier) {
            return connectionStatus.propagate(propagatedContext, supplier);
        }

        /**
         * Runs the synchronizations in the reverse order of their registration; every synchronization runs, also when a previous one fails.
         *
         * @return The publisher
         */
        private Mono<Void> complete() {
            List<ReactiveConnectionSynchronization> reversed = new ArrayList<>(synchronizations);
            Collections.reverse(reversed);
            return Flux.fromIterable(reversed)
                .concatMapDelayError(synchronization -> Mono.defer(() -> Mono.from(synchronization.onComplete())))
                .then();
        }
    }
}
