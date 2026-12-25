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
package io.micronaut.transaction.support;

import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.reactive.DefaultReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactiveConnectionSynchronization;
import io.micronaut.data.connection.reactive.ReactorConnectionOperations;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.exceptions.NoTransactionException;
import io.micronaut.transaction.exceptions.OracleTransactionPriorityException;
import io.micronaut.transaction.exceptions.TransactionSystemException;
import io.micronaut.transaction.exceptions.TransactionUsageException;
import io.micronaut.transaction.exceptions.UnexpectedRollbackException;
import io.micronaut.transaction.reactive.ReactiveTransactionOperations;
import io.micronaut.transaction.reactive.ReactiveTransactionStatus;
import io.micronaut.transaction.reactive.ReactorReactiveTransactionOperations;
import org.reactivestreams.Publisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Abstract Reactor transaction operations.
 *
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 4.0.0
 */
@Internal
public abstract class AbstractReactorTransactionOperations<C> implements ReactorReactiveTransactionOperations<C> {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractReactorTransactionOperations.class);

    private final ReactorConnectionOperations<C> connectionOperations;
    private final AtomicBoolean nestedPropagationWarned = new AtomicBoolean();

    protected AbstractReactorTransactionOperations(@Parameter ReactorConnectionOperations<C> connectionOperations) {
        this.connectionOperations = connectionOperations;
    }

    @NonNull
    protected abstract Publisher<Void> beginTransaction(@NonNull ConnectionStatus<C> connectionStatus,
                                                        @NonNull TransactionDefinition transactionDefinition);

    @NonNull
    protected abstract Publisher<Void> commitTransaction(@NonNull ConnectionStatus<C> connectionStatus,
                                                         @NonNull TransactionDefinition transactionDefinition);

    @NonNull
    protected abstract Publisher<Void> rollbackTransaction(@NonNull ConnectionStatus<C> connectionStatus,
                                                           @NonNull TransactionDefinition transactionDefinition);

    @Override
    public boolean managesTransaction(ReactiveTransactionStatus<C> transactionStatus) {
        if (transactionStatus instanceof DefaultReactiveTransactionStatus<C> status) {
            return status.reactiveTransactionOperations == this;
        }
        return false;
    }

    @Override
    public final Optional<ReactiveTransactionStatus<C>> findTransactionStatus(ContextView contextView) {
        return ReactorPropagation.findAllContextElements(contextView, ReactiveTransactionStatus.class)
            .filter(this::managesTransaction)
            .map(e -> (ReactiveTransactionStatus<C>) e)
            .findFirst();
    }

    @Override
    @Nullable
    public final ReactiveTransactionStatus<C> getTransactionStatus(ContextView contextView) {
        return findTransactionStatus(contextView).orElse(null);
    }

    @Override
    @Nullable
    public final TransactionDefinition getTransactionDefinition(ContextView contextView) {
        ReactiveTransactionStatus<C> status = getTransactionStatus(contextView);
        return status == null ? null : status.getTransactionDefinition();
    }

    @Override
    @NonNull
    public final <T> Flux<T> withTransaction(@NonNull TransactionDefinition definition,
                                             @NonNull TransactionalCallback<C, T> handler) {
        Objects.requireNonNull(definition, "Transaction definition cannot be null");
        Objects.requireNonNull(handler, "Callback handler cannot be null");
        validateTransactionDefinition(definition);

        return Flux.deferContextual(contextView -> {
            @Nullable ReactiveTransactionStatus<C> transactionStatus = getTransactionStatus(contextView);
            return withTransactionFlux(transactionStatus, definition, handler);
        });
    }

    /**
     * @param definition The transaction definition
     * @return Whether this transaction manager supports the requested sessionless transaction mode.
     */
    protected boolean supportsSessionlessTransactions(TransactionDefinition definition) {
        return false;
    }

    /**
     * Validate a transaction definition before transactional work begins.
     *
     * @param definition The transaction definition
     */
    protected void validateTransactionDefinition(TransactionDefinition definition) {
        TransactionUtil.validateOracleSessionlessMode(definition, supportsSessionlessTransactions(definition));
    }

    /**
     * Execute the transaction with provided transaction status.
     *
     * @param transactionStatus The transaction status
     * @param definition        The definition
     * @param handler           The handler
     * @param <T>               The transaction type
     * @return The published result
     */
    protected <T> Flux<T> withTransactionFlux(@Nullable ReactiveTransactionStatus<C> transactionStatus, TransactionDefinition definition, TransactionalCallback<C, T> handler) {
        TransactionDefinition.Propagation propagationBehavior = definition.getPropagationBehavior();
        if (transactionStatus != null) {
            if (propagationBehavior == TransactionDefinition.Propagation.NOT_SUPPORTED || propagationBehavior == TransactionDefinition.Propagation.NEVER) {
                return Flux.error(propagationNotSupported(propagationBehavior));
            }
            if (propagationBehavior == TransactionDefinition.Propagation.REQUIRES_NEW) {
                return openNewConnectionAndTx(definition, handler);
            }
            warnIfNestedPropagation(propagationBehavior);
            return executeCallbackFlux(
                existingTransaction(transactionStatus, definition),
                handler
            ).onErrorMap(throwable -> normalizeJoinedScopeFailure(transactionStatus, throwable))
                .doOnError(throwable -> joinedScopeFailed(transactionStatus, definition, throwable));
        }
        if (propagationBehavior == TransactionDefinition.Propagation.MANDATORY) {
            return Flux.error(expectedTransaction());
        }
        return openNewConnectionAndTx(definition, handler);
    }

    /**
     * A nested scope joins the existing transaction: reactive transactions don't create a savepoint for it.
     */
    private void warnIfNestedPropagation(TransactionDefinition.Propagation propagationBehavior) {
        if (propagationBehavior == TransactionDefinition.Propagation.NESTED && nestedPropagationWarned.compareAndSet(false, true)) {
            LOG.warn("Reactive transactions don't support nested transactions: the work of a transaction with the NESTED propagation "
                + "joins the existing transaction without a savepoint, so its changes aren't rolled back when only the nested work fails. "
                + "This warning is logged once.");
        }
    }

    /**
     * The connection scope of a new transaction is marked as beginning a transaction: when it reuses the connection
     * of an enclosing scope, the transaction owns the connection for its subtree, see
     * {@link DefaultReactiveConnectionStatus}.
     */
    private <T> Flux<T> openNewConnectionAndTx(TransactionDefinition definition, TransactionalCallback<C, T> handler) {
        return connectionOperations.withConnectionFlux(definition.getConnectionDefinition(), connectionStatus -> {
                DefaultReactiveTransactionStatus<C> txStatus = new DefaultReactiveTransactionStatus<>(connectionStatus, true, definition, this);
                return executeTransactionFlux(txStatus, handler);
            }
        ).contextWrite(AbstractReactorTransactionOperations::beginsTransaction);
    }

    private static Context beginsTransaction(Context context) {
        return context.put(DefaultReactiveConnectionStatus.TRANSACTION_SCOPE, Boolean.TRUE);
    }

    @Override
    public <T> Mono<T> withTransactionMono(TransactionDefinition definition, Function<ReactiveTransactionStatus<C>, Mono<T>> handler) {
        Objects.requireNonNull(definition, "Transaction definition cannot be null");
        Objects.requireNonNull(handler, "Callback handler cannot be null");
        validateTransactionDefinition(definition);

        return Mono.deferContextual(contextView -> {
            ReactiveTransactionStatus<C> transactionStatus = getTransactionStatus(contextView);
            TransactionDefinition.Propagation propagationBehavior = definition.getPropagationBehavior();
            if (transactionStatus != null) {
                if (propagationBehavior == TransactionDefinition.Propagation.NOT_SUPPORTED || propagationBehavior == TransactionDefinition.Propagation.NEVER) {
                    return Mono.error(propagationNotSupported(propagationBehavior));
                }
                if (propagationBehavior == TransactionDefinition.Propagation.REQUIRES_NEW) {
                    return openNewConnectionAndTxMono(definition, handler);
                }
                warnIfNestedPropagation(propagationBehavior);
                return executeCallbackMono(
                    existingTransaction(transactionStatus, definition),
                    handler
                ).onErrorMap(throwable -> normalizeJoinedScopeFailure(transactionStatus, throwable))
                    .doOnError(throwable -> joinedScopeFailed(transactionStatus, definition, throwable));
            }
            if (propagationBehavior == TransactionDefinition.Propagation.MANDATORY) {
                return Mono.error(expectedTransaction());
            }
            return openNewConnectionAndTxMono(definition, handler);
        });
    }

    private <T> Mono<T> openNewConnectionAndTxMono(TransactionDefinition definition, Function<ReactiveTransactionStatus<C>, Mono<T>> handler) {
        return connectionOperations.withConnectionMono(definition.getConnectionDefinition(), connectionStatus ->
            executeTransactionMono(
                new DefaultReactiveTransactionStatus<>(connectionStatus, true, definition, this),
                handler
            )
        ).contextWrite(AbstractReactorTransactionOperations::beginsTransaction);
    }

    /**
     * Execute the transaction.
     *
     * @param txStatus The transaction status
     * @param handler  The callback
     * @param <R>      The callback result type
     * @return The callback result
     */
    @NonNull
    protected <R> Flux<R> executeTransactionFlux(@NonNull DefaultReactiveTransactionStatus<C> txStatus,
                                                 @NonNull TransactionalCallback<C, R> handler) {
        ReactiveConnectionStatus<C> connectionStatus = (ReactiveConnectionStatus<C>) txStatus.getConnectionStatus();
        connectionStatus.registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            public Publisher<Void> onCancel() {
                return doCancel(txStatus);
            }
        });
        return Flux.from(
            new SyncCompleteAndErrorPublisher<>(
                Mono.fromDirect(beginTransaction(txStatus.getConnectionStatus(), txStatus.getTransactionDefinition()))
                    .thenMany(Mono.just(txStatus))
                    .flatMap(status -> executeCallbackFlux(status, handler))
                    .onErrorMap(throwable -> normalizePriorityRollback(txStatus, throwable)),
                () -> doCommit(txStatus),
                throwable -> doRollback(txStatus, normalizePriorityRollback(txStatus, throwable)),
                false)
        );
    }

    /**
     * Execute the transaction.
     *
     * @param txStatus The transaction status
     * @param handler  The callback
     * @param <R>      The callback result type
     * @return The callback result
     */
    @NonNull
    protected <R> Mono<R> executeTransactionMono(@NonNull DefaultReactiveTransactionStatus<C> txStatus,
                                                 @NonNull Function<ReactiveTransactionStatus<C>, Mono<R>> handler) {

        ReactiveConnectionStatus<C> connectionStatus = (ReactiveConnectionStatus<C>) txStatus.getConnectionStatus();
        connectionStatus.registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            public Publisher<Void> onCancel() {
                return doCancel(txStatus);
            }

        });
        return Mono.from(
            new SyncCompleteAndErrorPublisher<>(
                Mono.fromDirect(beginTransaction(txStatus.getConnectionStatus(), txStatus.getTransactionDefinition()))
                    .thenMany(Mono.just(txStatus))
                    .flatMap(status -> executeCallbackMono(status, handler))
                    .onErrorMap(throwable -> normalizePriorityRollback(txStatus, throwable)),
                () -> doCommit(txStatus),
                throwable -> doRollback(txStatus, normalizePriorityRollback(txStatus, throwable)),
                true)
        );
    }

    /**
     * Execute the callback.
     *
     * @param status  The transaction status
     * @param handler The callback
     * @param <R>     The callback result type
     * @return The callback result
     */
    @NonNull
    protected <R> Flux<R> executeCallbackFlux(@NonNull ReactiveTransactionStatus<C> status,
                                              @NonNull TransactionalCallback<C, R> handler) {
        try {
            return Flux.just(status)
                .flatMap(handler::doInTransaction)
                .contextWrite(context -> addTxStatus(context, status));
        } catch (Exception e) {
            return Flux.error(new TransactionSystemException("Error invoking doInTransaction handler: " + e.getMessage(), e));
        }
    }

    /**
     * Execute the callback.
     *
     * @param status  The transaction status
     * @param handler The callback
     * @param <R>     The callback result type
     * @return The callback result
     */
    @NonNull
    protected <R> Mono<R> executeCallbackMono(@NonNull ReactiveTransactionStatus<C> status,
                                              @NonNull Function<ReactiveTransactionStatus<C>, Mono<R>> handler) {
        try {
            return Mono.just(status)
                .flatMap(handler)
                .contextWrite(context -> addTxStatus(context, status));
        } catch (Exception e) {
            return Mono.error(new TransactionSystemException("Error invoking doInTransaction handler: " + e.getMessage(), e));
        }
    }

    /**
     * Same as the synchronous transaction manager: a failure that triggers a rollback in a scope that joined
     * a transaction marks the transaction as rollback-only, even if the failure is recovered by the caller.
     *
     * @param existing   The transaction that was joined
     * @param definition The definition of the scope that joined it
     * @param throwable  The failure of the scope
     */
    private void joinedScopeFailed(ReactiveTransactionStatus<C> existing, TransactionDefinition definition, Throwable throwable) {
        if (throwable instanceof OracleTransactionPriorityException) {
            // Oracle has rolled back the whole transaction: it must be rolled back whatever the propagation
            // and the rollback rules of the scope, even if the caller recovers the failure
            markFailedByJoinedScope(existing);
            return;
        }
        if (definition.getPropagationBehavior() == TransactionDefinition.Propagation.NESTED) {
            // The failure of a nested scope doesn't affect the transaction it runs in
            return;
        }
        if (rollbackOn(definition, throwable)) {
            markFailedByJoinedScope(existing);
        }
    }

    /**
     * The failure of a scope that joined a transaction reaches the caller before the transaction that owns
     * the connection completes: an Oracle priority rollback is normalized there, so that the propagation
     * and the rollback rules of the scope don't apply to it.
     *
     * @param existing  The transaction that was joined
     * @param throwable The failure of the scope
     * @return The normalized failure
     */
    private Throwable normalizeJoinedScopeFailure(ReactiveTransactionStatus<C> existing, Throwable throwable) {
        if (existing instanceof DefaultReactiveTransactionStatus<C> status) {
            return normalizePriorityRollback(status, throwable);
        }
        return throwable;
    }

    /**
     * Applies the rollback rules of a definition. A rule that fails can't decide to commit the work:
     * the transaction is rolled back and the failure of the rule is added to the failure of the work.
     * Same as the asynchronous adapter, any failure of the rule is handled, including a checked exception
     * thrown without being declared, for example by a Kotlin implementation.
     *
     * @param definition The transaction definition
     * @param throwable  The failure of the work
     * @return Whether the work is rolled back
     */
    // Sonar java:S1181 -- whatever the rule throws, the transaction must not commit the failed work
    @SuppressWarnings("java:S1181")
    private static boolean rollbackOn(TransactionDefinition definition, Throwable throwable) {
        try {
            return definition.rollbackOn(throwable);
        } catch (Throwable ruleFailure) {
            if (ruleFailure != throwable) {
                throwable.addSuppressed(ruleFailure);
            }
            return true;
        }
    }

    /**
     * Marks the transaction that a scope joined as rollback-only because the scope was cancelled, same as if it had
     * failed. It has no effect on a scope that began its transaction, or that is nested in one.
     *
     * @param status The status of the scope
     * @since 5.3.0
     */
    public final void joinedScopeCancelled(@NonNull ReactiveTransactionStatus<C> status) {
        if (!status.isNewTransaction() && status.getTransactionDefinition().getPropagationBehavior() != TransactionDefinition.Propagation.NESTED) {
            markFailedByJoinedScope(status);
        }
    }

    /**
     * Marks a transaction as rollback-only because a scope that joined it failed. Unlike a transaction marked with
     * {@link ReactiveTransactionStatus#setRollbackOnly()}, it can't complete normally: when its work completes,
     * it is rolled back and fails with {@link UnexpectedRollbackException}.
     *
     * @param existing The transaction status found in the context, which can be the status of a scope that joined the transaction
     * @since 5.3.0
     */
    protected void markFailedByJoinedScope(@NonNull ReactiveTransactionStatus<C> existing) {
        switch (existing) {
            case JoinedReactiveTransactionStatus<C> joined -> markFailedByJoinedScope(joined.existing);
            case DefaultReactiveTransactionStatus<C> status -> status.failedByJoinedScope = true;
            default -> existing.setRollbackOnly();
        }
    }

    /**
     * Records that a scope that joined the transaction failed, for an implementation that
     * overrides {@link #markFailedByJoinedScope(ReactiveTransactionStatus)}.
     *
     * @param status The status of the transaction
     * @since 5.3.0
     */
    protected final void setFailedByJoinedScope(@NonNull DefaultReactiveTransactionStatus<C> status) {
        status.failedByJoinedScope = true;
    }

    /**
     * @param status The status of the transaction
     * @return Whether a scope that joined the transaction failed
     * @since 5.3.0
     */
    protected final boolean isFailedByJoinedScope(@NonNull DefaultReactiveTransactionStatus<C> status) {
        return status.failedByJoinedScope;
    }

    /**
     * @return The failure of a transaction that was rolled back because a scope that joined it failed
     * @since 5.3.0
     */
    protected static UnexpectedRollbackException unexpectedRollback() {
        return new UnexpectedRollbackException("Transaction rolled back because it has been marked as rollback-only");
    }

    private ReactiveTransactionStatus<C> existingTransaction(ReactiveTransactionStatus<C> existing, TransactionDefinition transactionDefinition) {
        return new JoinedReactiveTransactionStatus<>(existing, transactionDefinition, this);
    }

    /**
     * Cancels the TX operation.
     *
     * @param status The TX status
     * @return the canceling publisher
     */
    @NonNull
    protected Publisher<Void> doCancel(@NonNull DefaultReactiveTransactionStatus<C> status) {
        // Default behaviour is to commit the TX
        return doCommit(status);
    }

    @NonNull
    private Publisher<Void> doCommit(@NonNull DefaultReactiveTransactionStatus<C> status) {
        return commitOrRollbackOnly(status).as(flux -> doFinish(flux, status));
    }

    /**
     * Commits the transaction, or rolls it back if it's marked as rollback-only.
     *
     * @param status The transaction status
     * @return The publisher
     */
    @NonNull
    private Flux<Void> commitOrRollbackOnly(@NonNull DefaultReactiveTransactionStatus<C> status) {
        Flux<Void> op;
        try {
            if (status.isRollbackOnly()) {
                op = Flux.from(rollbackTransaction(status.getConnectionStatus(), status.getTransactionDefinition()));
                if (status.failedByJoinedScope) {
                    // Same as the synchronous transaction manager: the scopes that completed normally expect a commit
                    op = op.thenMany(Flux.defer(() -> {
                        status.completed = true;
                        return Flux.error(unexpectedRollback());
                    }));
                }
            } else {
                op = Flux.from(commitTransaction(status.getConnectionStatus(), status.getTransactionDefinition()));
            }
        } catch (Exception e) {
            // Sometimes an exception can be thrown creating the publishers for rollback or commit.
            // An example of this, is if the connection has been closed prematurely by the DBMS.
            // We should ensure we always return a Publisher to allow downstream consumers to properly
            // detect and handle these type of errors.
            op = Flux.error(e);
        }
        op = op.onErrorMap(throwable -> normalizePriorityRollback(status, throwable))
            .onErrorResume(OracleTransactionPriorityException.class,
                exception -> status.isRollbackOnly()
                    ? Mono.error(exception)
                    : rollbackAfterPriorityCommitFailure(status, exception));
        return op;
    }

    private Publisher<Void> rollbackAfterPriorityCommitFailure(@NonNull DefaultReactiveTransactionStatus<C> status,
                                                               @NonNull OracleTransactionPriorityException commitException) {
        Flux<Void> rollback;
        try {
            rollback = Flux.from(rollbackTransaction(status.getConnectionStatus(), status.getTransactionDefinition()));
        } catch (Exception rollbackException) {
            commitException.addSuppressed(rollbackException);
            return Mono.error(commitException);
        }
        return rollback
            .onErrorResume(rollbackException -> {
                if (LOG.isWarnEnabled()) {
                    LOG.warn("Error occurred during Oracle priority transaction rollback: " + rollbackException.getMessage(), rollbackException);
                }
                if (!commitException.equals(rollbackException)) {
                    commitException.addSuppressed(rollbackException);
                }
                return Mono.empty();
            })
            .then(Mono.error(commitException));
    }

    @NonNull
    private Publisher<Void> doRollback(@NonNull DefaultReactiveTransactionStatus<C> status, @NonNull Throwable throwable) {
        TransactionDefinition definition = status.getTransactionDefinition();
        if (!(throwable instanceof OracleTransactionPriorityException) && !rollbackOn(definition, throwable)) {
            // Same as the synchronous transaction manager: the exception doesn't trigger a rollback, commit the work
            return commitOrRollbackOnly(status)
                .onErrorResume(commitError -> {
                    if (commitError != throwable) {
                        if (LOG.isWarnEnabled()) {
                            LOG.warn("Error occurred during transaction commit: " + commitError.getMessage(), commitError);
                        }
                        throwable.addSuppressed(commitError);
                    }
                    return Mono.error(throwable);
                })
                .as(flux -> doFinish(flux, status));
        }
        // The error is signalled to the subscriber, as with the synchronous transaction manager it is logged only at debug level
        if (LOG.isDebugEnabled()) {
            LOG.debug("Rolling back transaction on error: " + throwable.getMessage(), throwable);
        }
        Flux<Void> abort;
        try {
            abort = Flux.from(rollbackTransaction(status.getConnectionStatus(), definition));
        } catch (Exception e) {
            // Sometimes an exception can be thrown creating the publishers for rollback or commit.
            // An example of this, is if the connection has been closed prematurely by the DBMS.
            // We should ensure we always return a Publisher to allow downstream consumers to properly
            // detect and handle these type of errors.
            abort = Flux.error(e);
        }
        return abort.onErrorResume((rollbackError) -> {
            if (rollbackError != throwable && LOG.isWarnEnabled()) {
                LOG.warn("Error occurred during transaction rollback: " + rollbackError.getMessage(), rollbackError);
            }
            return Mono.error(throwable);
        }).as(flux -> doFinish(flux, status));
    }

    /**
     * Determines whether an error represents an Oracle priority rollback for the
     * current reactive transaction. Implementations backed by a vendor-specific
     * driver can override this to validate the connection and driver exception.
     *
     * @param status The transaction status
     * @param throwable The transaction error
     * @return Whether the error represents an Oracle priority rollback
     */
    protected boolean isOracleTransactionPriorityRollback(@NonNull DefaultReactiveTransactionStatus<C> status,
                                                          @NonNull Throwable throwable) {
        return false;
    }

    private Throwable normalizePriorityRollback(@NonNull DefaultReactiveTransactionStatus<C> status,
                                                @NonNull Throwable throwable) {
        if (throwable instanceof OracleTransactionPriorityException) {
            return throwable;
        }
        if (isOracleTransactionPriorityRollback(status, throwable)) {
            return new OracleTransactionPriorityException(
                "Oracle rolled back this transaction because it blocked a higher-priority transaction",
                throwable
            );
        }
        return throwable;
    }

    private <T> Publisher<Void> doFinish(Flux<T> flux, DefaultReactiveTransactionStatus<C> status) {
        return flux.hasElements().map(ignore -> {
            status.completed = true;
            return ignore;
        }).then();
    }

    /**
     * Marks the transaction as completed, for an implementation that overrides
     * {@link #executeTransactionFlux(DefaultReactiveTransactionStatus, TransactionalCallback)} and
     * {@link #executeTransactionMono(DefaultReactiveTransactionStatus, Function)} to complete the transaction itself.
     *
     * @param status The transaction status
     * @since 5.3.0
     */
    protected final void markCompleted(@NonNull DefaultReactiveTransactionStatus<C> status) {
        status.completed = true;
    }

    @NonNull
    private Context addTxStatus(@NonNull Context context, @NonNull ReactiveTransactionStatus<C> status) {
        context = ReactorPropagation.addContextElement(context, status.getConnectionStatus());
        context = ReactorPropagation.addContextElement(context, status);
        return context;
    }

    @NonNull
    private NoTransactionException expectedTransaction() {
        return new NoTransactionException("Expected an existing transaction, but none was found in the Reactive context.");
    }

    @NonNull
    private TransactionUsageException propagationNotSupported(TransactionDefinition.Propagation propagationBehavior) {
        return new TransactionUsageException("Found an existing transaction but propagation behaviour doesn't support it: " + propagationBehavior);
    }

    /**
     * Represents the current reactive transaction status.
     *
     * @param <C> The connection type
     */
    protected static class DefaultReactiveTransactionStatus<C> implements ReactiveTransactionStatus<C> {
        private final ConnectionStatus<C> connectionStatus;
        private final boolean isNew;
        private final TransactionDefinition transactionDefinition;
        private final ReactiveTransactionOperations<C> reactiveTransactionOperations;
        private boolean rollbackOnly;
        private boolean failedByJoinedScope;
        private boolean completed;

        public DefaultReactiveTransactionStatus(ConnectionStatus<C> connectionStatus,
                                                boolean isNew,
                                                TransactionDefinition transactionDefinition,
                                                ReactiveTransactionOperations<C> reactiveTransactionOperations) {
            this.connectionStatus = connectionStatus;
            this.isNew = isNew;
            this.transactionDefinition = transactionDefinition;
            this.reactiveTransactionOperations = reactiveTransactionOperations;
        }

        @Override
        public ConnectionStatus<C> getConnectionStatus() {
            return connectionStatus;
        }

        @Override
        public TransactionDefinition getTransactionDefinition() {
            return transactionDefinition;
        }

        @Override
        public C getConnection() {
            return connectionStatus.getConnection();
        }

        @Override
        public boolean isNewTransaction() {
            return isNew;
        }

        @Override
        public void setRollbackOnly() {
            this.rollbackOnly = true;
        }

        @Override
        public boolean isRollbackOnly() {
            return rollbackOnly || failedByJoinedScope;
        }

        @Override
        public boolean isCompleted() {
            return completed;
        }
    }

    /**
     * The status of a scope that joined an existing transaction.
     *
     * @param <C> The connection type
     */
    private static final class JoinedReactiveTransactionStatus<C> extends DefaultReactiveTransactionStatus<C> {

        private final ReactiveTransactionStatus<C> existing;

        private JoinedReactiveTransactionStatus(ReactiveTransactionStatus<C> existing,
                                                TransactionDefinition transactionDefinition,
                                                ReactiveTransactionOperations<C> reactiveTransactionOperations) {
            super(existing.getConnectionStatus(), false, transactionDefinition, reactiveTransactionOperations);
            this.existing = existing;
        }

        @Override
        public void setRollbackOnly() {
            existing.setRollbackOnly();
        }

        @Override
        public boolean isRollbackOnly() {
            return existing.isRollbackOnly();
        }

        @Override
        public boolean isCompleted() {
            return existing.isCompleted();
        }
    }
}
