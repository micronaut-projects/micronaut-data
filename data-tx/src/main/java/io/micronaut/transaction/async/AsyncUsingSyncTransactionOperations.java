/*
 * Copyright 2017-2022 original authors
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
package io.micronaut.transaction.async;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.transaction.SynchronousTransactionManager;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.TransactionStatus;
import io.micronaut.transaction.exceptions.OracleTransactionPriorityException;
import io.micronaut.transaction.support.AbstractTransactionOperations;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * Implementation of the asynchronous transaction manager using a synchronous transaction manager.
 *
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 3.5.0
 */
@Internal
public final class AsyncUsingSyncTransactionOperations<C> implements AsyncTransactionOperations<C> {

    private final SynchronousTransactionManager<C> synchronousTransactionManager;

    public AsyncUsingSyncTransactionOperations(SynchronousTransactionManager<C> synchronousTransactionManager) {
        this.synchronousTransactionManager = synchronousTransactionManager;
    }

    @Override
    public boolean managesTransaction(AsyncTransactionStatus<C> transactionStatus) {
        if (transactionStatus instanceof DefaultAsyncTransactionStatus<C> status) {
            return status.operations == this;
        }
        return false;
    }

    @Override
    public <T extends @Nullable Object> CompletionStage<T> withTransaction(TransactionDefinition definition,
                                                                          Function<AsyncTransactionStatus<C>, CompletionStage<T>> handler) {
        CompletableFuture<T> newResult = new CompletableFuture<>();
        TransactionStatus<C> status = begin(definition);
        CompletionStage<T> result;
        PropagatedContext propagatedContext = PropagatedContext.getOrEmpty();
        try {
            DefaultAsyncTransactionStatus<C> txStatus = new DefaultAsyncTransactionStatus<>(status, this);
            result = txStatus.propagate(propagatedContext.plus(status), () -> handler.apply(txStatus));
        } catch (Throwable e) {
            CompletableFuture<T> r = new CompletableFuture<>();
            r.completeExceptionally(e);
            result = r;
        }

        // Last step to complete the TX, we need to use `withState` to properly setup thread-locals for the TX manager
        result.whenComplete((o, throwable) -> {
            propagatedContext.propagate(() -> {
                complete(definition, status, o, throwable, newResult);
                return null;
            });
        });
        return newResult;
    }

    /**
     * Completes the transaction once the work has completed, then completes the result returned to the caller.
     *
     * @param definition The transaction definition
     * @param status     The transaction status
     * @param value      The value of the work
     * @param throwable  The failure of the work, or {@code null}
     * @param newResult  The result returned to the caller
     * @param <T>        The value type
     */
    private <T extends @Nullable Object> void complete(TransactionDefinition definition,
                                                       TransactionStatus<C> status,
                                                       T value,
                                                       @Nullable Throwable throwable,
                                                       CompletableFuture<T> newResult) {
        Throwable failure = complete(definition, status, throwable);
        if (failure == null) {
            newResult.complete(value);
        } else {
            newResult.completeExceptionally(failure);
        }
    }

    /**
     * Whether the transaction manager keeps its transactions in the propagated context rather than in thread-bound
     * state, so that a transaction can begin and complete on different threads.
     *
     * @return true if transactions are bound to the propagated context
     * @since 5.3.0
     */
    @Internal
    public boolean isPropagatedContextBound() {
        return synchronousTransactionManager instanceof AbstractTransactionOperations<?, ?>;
    }

    /**
     * Whether beginning a transaction with the definition may wait for a connection, which is the case unless it joins
     * the transaction propagated in the current context.
     *
     * @param definition The transaction definition
     * @return true if beginning may block
     * @since 5.3.0
     */
    @Internal
    public boolean beginMayBlock(TransactionDefinition definition) {
        TransactionDefinition.Propagation propagation = definition.getPropagationBehavior();
        return propagation == TransactionDefinition.Propagation.REQUIRES_NEW
            || propagation == TransactionDefinition.Propagation.NOT_SUPPORTED
            || synchronousTransactionManager.findTransactionStatus().isEmpty();
    }

    /**
     * Begins a transaction, in the propagated context of the current thread.
     *
     * @param definition The transaction definition
     * @return The transaction status
     * @since 5.3.0
     */
    @Internal
    public TransactionStatus<C> begin(TransactionDefinition definition) {
        return synchronousTransactionManager.getTransaction(definition);
    }

    /**
     * The context to run the transactional work in.
     *
     * @param propagatedContext The context the transaction was begun in
     * @param status            The transaction status
     * @return The context with the transaction and its connection
     * @since 5.3.0
     */
    @Internal
    public PropagatedContext transactionContext(PropagatedContext propagatedContext, TransactionStatus<C> status) {
        DefaultAsyncTransactionStatus<C> txStatus = new DefaultAsyncTransactionStatus<>(status, this);
        return propagatedContext.plus(status).plus(status.getConnectionStatus()).plus(txStatus);
    }

    /**
     * Completes the transaction once the work has completed: rolls it back if the failure of the work triggers a
     * rollback, otherwise commits it.
     *
     * @param definition The transaction definition
     * @param status     The transaction status
     * @param throwable  The failure of the work, or {@code null}
     * @return The failure to report to the caller, or {@code null} if the work succeeded and was committed
     * @since 5.3.0
     */
    // Sonar java:S1181 -- the outcome must be reported whatever the transaction manager throws, errors included
    @Internal
    @SuppressWarnings("java:S1181")
    @Nullable
    public Throwable complete(TransactionDefinition definition, TransactionStatus<C> status, @Nullable Throwable throwable) {
        if (throwable != null) {
            Throwable rollbackFailure;
            try {
                rollbackFailure = rollbackFailure(definition, status, throwable);
            } catch (Throwable ruleFailure) {
                // A rollback rule that fails can't decide to commit the work: roll it back
                if (ruleFailure != throwable) {
                    throwable.addSuppressed(ruleFailure);
                }
                rollbackFailure = throwable;
            }
            if (rollbackFailure != null) {
                rollback(status);
                return rollbackFailure;
            }
        }
        // Same as the synchronous transaction manager: an exception that doesn't trigger a rollback commits the work
        try {
            synchronousTransactionManager.commit(status);
        } catch (Throwable e) {
            return e;
        }
        return throwable;
    }

    /**
     * Rolls the transaction back. A failed rollback is not reported.
     *
     * @param status The transaction status
     * @since 5.3.0
     */
    @Internal
    @SuppressWarnings("java:S1181")
    public void rollback(TransactionStatus<C> status) {
        try {
            synchronousTransactionManager.rollback(status);
        } catch (Throwable e) {
            // The failure of the work is the failure returned to the caller
        }
    }

    /**
     * Same as the synchronous transaction manager: an Oracle priority rollback is detected before the rollback rules
     * of the definition are applied, because Oracle requires the transaction to be rolled back.
     *
     * @param definition The transaction definition
     * @param status     The transaction status
     * @param throwable  The failure of the work
     * @return The failure to return to the caller after the rollback, or {@code null} if the work is committed
     */
    @Nullable
    private Throwable rollbackFailure(TransactionDefinition definition, TransactionStatus<C> status, Throwable throwable) {
        // A dependent stage reports the failure wrapped in a CompletionException
        Throwable failure = throwable instanceof CompletionException && throwable.getCause() != null ? throwable.getCause() : throwable;
        OracleTransactionPriorityException priorityRollback = priorityRollback(status, failure);
        if (priorityRollback != null) {
            return priorityRollback == failure ? throwable : priorityRollback;
        }
        return definition.rollbackOn(failure) ? throwable : null;
    }

    @Nullable
    private OracleTransactionPriorityException priorityRollback(TransactionStatus<C> status, Throwable failure) {
        if (synchronousTransactionManager instanceof AbstractTransactionOperations<?, C> transactionOperations) {
            return transactionOperations.findOracleTransactionPriorityRollback(status, failure);
        }
        return failure instanceof OracleTransactionPriorityException priorityException ? priorityException : null;
    }

    private record DefaultAsyncTransactionStatus<T>(
        TransactionStatus<T> status,
        AsyncTransactionOperations<T> operations) implements AsyncTransactionStatus<T> {

        @Override
        public ConnectionStatus<T> getConnectionStatus() {
            return status.getConnectionStatus();
        }

        @Override
        public boolean isNewTransaction() {
            return status.isNewTransaction();
        }

        @Override
        public void setRollbackOnly() {
            status.setRollbackOnly();
        }

        @Override
        public boolean isRollbackOnly() {
            return status.isRollbackOnly();
        }

        @Override
        public boolean isCompleted() {
            return status.isCompleted();
        }

        @Override
        public TransactionDefinition getTransactionDefinition() {
            return status.getTransactionDefinition();
        }

        @Override
        @NonNull
        public T getConnection() {
            return status.getConnection();
        }
    }
}
