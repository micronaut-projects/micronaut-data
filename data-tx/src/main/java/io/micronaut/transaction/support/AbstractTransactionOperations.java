/*
 * Copyright 2017-2023 original authors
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

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.SynchronousConnectionManager;
import io.micronaut.data.connection.support.AbstractConnectionOperations;
import io.micronaut.data.connection.support.DefaultConnectionStatus;
import io.micronaut.transaction.SynchronousTransactionManager;
import io.micronaut.transaction.TransactionCallback;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.TransactionOperations;
import io.micronaut.transaction.TransactionStatus;
import io.micronaut.transaction.exceptions.IllegalTransactionStateException;
import io.micronaut.transaction.exceptions.NestedTransactionNotSupportedException;
import io.micronaut.transaction.exceptions.OracleTransactionPriorityException;
import io.micronaut.transaction.exceptions.TransactionException;
import io.micronaut.transaction.exceptions.TransactionUsageException;
import io.micronaut.transaction.exceptions.UnexpectedRollbackException;
import io.micronaut.transaction.impl.DefaultTransactionStatus;
import io.micronaut.transaction.impl.InternalTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Optional;

/**
 * Abstract transaction operations.
 * Partially based on https://github.com/spring-projects/spring-framework/blob/main/spring-tx/src/main/java/org/springframework/transaction/support/AbstractPlatformTransactionManager.java
 *
 * @param <T> The transaction type
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 4.0.0
 */
@Internal
public abstract class AbstractTransactionOperations<T extends InternalTransaction<C>, C>
    extends AbstractPropagatedStatusTransactionOperations<T, C> implements TransactionOperations<C>, SynchronousTransactionManager<C> {

    private static final Runnable NO_RELEASE = () -> {
        // The connection is released by the scope that executes the transaction
    };

    protected final Logger logger = LoggerFactory.getLogger(getClass());

    protected final ConnectionOperations<C> connectionOperations;
    @Nullable
    protected final SynchronousConnectionManager<C> synchronousConnectionManager;

    public AbstractTransactionOperations(ConnectionOperations<C> connectionOperations,
                                         @Nullable SynchronousConnectionManager<C> synchronousConnectionManager) {
        this.connectionOperations = connectionOperations;
        this.synchronousConnectionManager = synchronousConnectionManager;
    }

    @Override
    public boolean managesTransaction(TransactionStatus<C> transactionStatus) {
        if (transactionStatus instanceof DefaultTransactionStatus<C> status) {
            return status.isTransactionOf(this);
        }
        return false;
    }

    /**
     * Returns connection definition.
     *
     * @param transactionDefinition The transaction definition
     * @return connection definition
     */
    protected ConnectionDefinition getConnectionDefinition(TransactionDefinition transactionDefinition) {
        return transactionDefinition.getConnectionDefinition();
    }

    /**
     * Create transaction status without open transaction.
     *
     * @param connectionStatus The connection status
     * @param definition       The transaction definition
     * @return new transaction status
     */
    protected abstract T createNoTxTransactionStatus(@NonNull ConnectionStatus<C> connectionStatus,
                                                     @NonNull TransactionDefinition definition);

    /**
     * Create transaction status with new transaction.
     *
     * @param connectionStatus The connection status
     * @param definition       The transaction definition
     * @return new transaction status
     */
    protected abstract T createNewTransactionStatus(@NonNull ConnectionStatus<C> connectionStatus,
                                                    @NonNull TransactionDefinition definition);

    /**
     * Create transaction status with existing transaction.
     *
     * @param definition          The transaction definition
     * @param existingTransaction The existing transaction
     * @return new transaction status
     */
    protected abstract T createExistingTransactionStatus(@NonNull TransactionDefinition definition,
                                                         @NonNull T existingTransaction);

    /**
     * Creates the status of work joined to the transaction that the owner of a supplied connection controls.
     * Called for connections supplied with {@code ownerControlsTransaction} set, see
     * {@link ConnectionOperations#executeWithConnection(Object, ConnectionDefinition, boolean, java.util.function.Function)}.
     *
     * @param connectionStatus   The status of the supplied connection
     * @param definition         The transaction definition
     * @param suppliedConnection The state of the supplied connection, which receives the rollback
     * @return The status
     * @since 5.3.0
     */
    protected T createOwnerTransactionStatus(@NonNull ConnectionStatus<C> connectionStatus,
                                             @NonNull TransactionDefinition definition,
                                             DefaultConnectionStatus.SuppliedConnection suppliedConnection) {
        throw new UnsupportedOperationException(getClass().getName() + " cannot join the transaction of a supplied connection");
    }

    private DefaultConnectionStatus.@Nullable SuppliedConnection ownerControlledConnection(@Nullable ConnectionStatus<C> connectionStatus) {
        if (connectionStatus instanceof DefaultConnectionStatus<C> defaultStatus
            && defaultStatus.getSuppliedConnection() != null
            && defaultStatus.getSuppliedConnection().isOwnerControlsTransaction()) {
            return defaultStatus.getSuppliedConnection();
        }
        return null;
    }

    private T joinOwnerTransaction(@NonNull TransactionDefinition definition,
                                   @NonNull ConnectionStatus<C> connectionStatus,
                                   DefaultConnectionStatus.SuppliedConnection suppliedConnection) {
        validateExistingTransaction(definition);
        if (suppliedConnection.isRollbackOnly()) {
            // Work joined earlier rolled back and its exception was handled: the owner's transaction is doomed
            throw new UnexpectedRollbackException("Transaction rolled back because the owner's transaction of the supplied connection has been marked as rollback-only");
        }
        T transaction = switch (definition.getPropagationBehavior()) {
            case SUPPORTS, NOT_SUPPORTED -> createNoTxTransactionStatus(connectionStatus, definition);
            default -> createOwnerTransactionStatus(connectionStatus, definition, suppliedConnection);
        };
        transaction.bindConnectionSynchronizationsToTransaction();
        // Only a nested transaction begins: a savepoint in the owner's transaction
        beginOrCleanup(transaction);
        return transaction;
    }

    @Override
    protected boolean appliesToCurrentConnection(T transactionStatus) {
        // Work on a connection the caller supplied runs apart from the transactions around it: a transaction
        // started there begins on the supplied connection instead of joining one on another connection
        if (connectionOperations instanceof AbstractConnectionOperations<C> operations && !operations.hasSuppliedConnections()) {
            // No connection was ever supplied: skip looking up the current connection
            return true;
        }
        return connectionOperations.findConnectionStatus()
            .filter(status -> status instanceof DefaultConnectionStatus<?> defaultStatus && defaultStatus.isSupplied())
            .map(status -> status.getConnection() == transactionStatus.getConnection())
            .orElse(true);
    }

    @Override
    public boolean hasConnection() {
        return connectionOperations.findConnectionStatus().isPresent();
    }

    @Override
    protected final <R extends @Nullable Object> R doExecute(@NonNull TransactionDefinition definition, @NonNull TransactionCallback<C, R> callback) {
        if (synchronousConnectionManager == null) {
            return doExecuteWithoutSynchronousConnectionManager(definition, callback);
        }
        return executeTransactional(getTransaction(definition), callback, definition);
    }

    // Sonar java:S1181 -- the suspended transaction must be resumed after any failure, errors included
    @SuppressWarnings("java:S1181")
    private <R extends @Nullable Object> R doExecuteWithoutSynchronousConnectionManager(TransactionDefinition definition, TransactionCallback<C, R> callback) {
        Optional<T> existingTransactionOptional = findTransactionStatusInternal();
        if (existingTransactionOptional.isEmpty()) {
            ConnectionStatus<C> currentConnection = connectionOperations.findConnectionStatus().orElse(null);
            DefaultConnectionStatus.SuppliedConnection ownerControlled = ownerControlledConnection(currentConnection);
            if (currentConnection != null && ownerControlled != null) {
                if (definition.getPropagationBehavior() == TransactionDefinition.Propagation.REQUIRES_NEW) {
                    return connectionOperations.execute(
                        ConnectionDefinition.REQUIRES_NEW,
                        newConnectionStatus -> executeTransactional(createAndBeginOrCleanup(definition, newConnectionStatus), callback, definition)
                    );
                }
                return executeTransactional(joinOwnerTransaction(definition, currentConnection, ownerControlled), callback, definition);
            }
            return connectionOperations.execute(
                txConnectionDefinition(definition),
                connectionStatus -> executeTransactional(createAndBeginOrCleanup(definition, connectionStatus), callback, definition)
            );
        }
        T existingTransaction = existingTransactionOptional.get();
        validateExistingTransaction(definition);
        if (definition.getPropagationBehavior() == TransactionDefinition.Propagation.REQUIRES_NEW ||  definition.getPropagationBehavior() == TransactionDefinition.Propagation.NOT_SUPPORTED) {
            doSuspend(existingTransaction);
            ResumeOnce resume = new ResumeOnce(existingTransaction);
            try {
                return connectionOperations.execute(
                    ConnectionDefinition.REQUIRES_NEW,
                    connectionStatus -> {
                        T newTransaction = createTransaction(definition, connectionStatus);
                        newTransaction.registerInvocationSynchronization(new TransactionSynchronization() {
                            @Override
                            public void afterCompletion(Status status) {
                                resume.run();
                            }
                        });
                        bindToConnectionScope(newTransaction);
                        beginOrCleanup(newTransaction);
                        return executeTransactional(newTransaction, callback, definition);
                    }
                );
            } catch (RuntimeException | Error e) {
                // The new transaction didn't complete: the connection couldn't be acquired, or the transaction couldn't begin
                runAfterBeginFailure(resume, e);
                throw e;
            }
        }
        T existingTransactionStatus = createExistingTransactionStatus(definition, existingTransaction);
        begin(existingTransactionStatus);
        return executeTransactional(existingTransactionStatus, callback, definition);
    }

    // Sonar java:S1181 -- the suspended transaction must be resumed after any failure, errors included
    @SuppressWarnings("java:S1181")
    @NonNull
    @Override
    public T getTransaction(TransactionDefinition definition) throws TransactionException {
        validateTransactionDefinition(definition);
        boolean debugEnabled = logger.isDebugEnabled();
        if (debugEnabled) {
            logger.debug("Getting transaction for definition [{}]", definition);
        }
        if (synchronousConnectionManager == null) {
            throw new TransactionUsageException("Synchronous connection manager not supported!");
        }
        final T existingTransaction = findTransactionStatusInternal().orElse(null);
        if (existingTransaction == null) {
            if (debugEnabled) {
                logger.debug("Creating a new transaction with definition [{}]", definition);
            }
            return getTransactionWithoutExistingTransaction(definition, synchronousConnectionManager);
        }
        if (debugEnabled) {
            logger.debug("Found existing transaction [{}]", existingTransaction);
        }
        validateExistingTransaction(definition);
        if (definition.getPropagationBehavior() == TransactionDefinition.Propagation.REQUIRES_NEW || definition.getPropagationBehavior() == TransactionDefinition.Propagation.NOT_SUPPORTED) {
            doSuspend(existingTransaction);
            ConnectionStatus<C> newConnection;
            try {
                newConnection = synchronousConnectionManager.getConnection(ConnectionDefinition.REQUIRES_NEW);
            } catch (RuntimeException | Error e) {
                runAfterBeginFailure(() -> doResume(existingTransaction), e);
                throw e;
            }
            return createAndBeginTransaction(definition, newConnection, () -> {
                try {
                    doResume(existingTransaction);
                } finally {
                    synchronousConnectionManager.complete(newConnection);
                }
            });
        }
        T existingTransactionStatus = createExistingTransactionStatus(definition, existingTransaction);
        begin(existingTransactionStatus);
        return existingTransactionStatus;
    }

    private T getTransactionWithoutExistingTransaction(TransactionDefinition definition,
                                                       SynchronousConnectionManager<C> connectionManager) {
        ConnectionStatus<C> connectionStatus = connectionOperations.findConnectionStatus().orElse(null);
        DefaultConnectionStatus.SuppliedConnection ownerControlled = ownerControlledConnection(connectionStatus);
        if (connectionStatus == null
            || ownerControlled != null && definition.getPropagationBehavior() == TransactionDefinition.Propagation.REQUIRES_NEW) {
            ConnectionStatus<C> newConnectionStatus = connectionManager.getConnection(
                connectionStatus == null ? txConnectionDefinition(definition) : ConnectionDefinition.REQUIRES_NEW);
            return createAndBeginTransaction(definition, newConnectionStatus,
                () -> connectionManager.complete(newConnectionStatus));
        }
        if (ownerControlled != null) {
            return joinOwnerTransaction(definition, connectionStatus, ownerControlled);
        }
        return createAndBeginTransactionOnExistingConnection(definition, connectionStatus);
    }

    /**
     * Begin a new transaction with semantics according to the given transaction
     * definition. Does not have to care about applying the propagation behavior,
     * as this has already been handled by this abstract manager.
     * <p>This method gets called when the transaction manager has decided to actually
     * start a new transaction. Either there wasn't any transaction before, or the
     * previous transaction has been suspended.
     *
     * @param tx The transaction
     */
    protected abstract void doBegin(T tx);

    /**
     * Perform an actual commit of the given transaction.
     * <p>An implementation does not need to check the "new transaction" flag
     * or the rollback-only flag; this will already have been handled before.
     * Usually, a straight commit will be performed on the transaction object
     * contained in the passed-in status.
     *
     * @param tx The transaction
     */
    protected abstract void doCommit(T tx);

    /**
     * Perform an actual rollback of the given transaction.
     * <p>An implementation does not need to check the "new transaction" flag;
     * this will already have been handled before. Usually, a straight rollback
     * will be performed on the transaction object contained in the passed-in status.
     *
     * @param tx The transaction
     */
    protected abstract void doRollback(T tx);

    /**
     * Alternative of the {@link #doBegin(InternalTransaction)} intended for a nested transaction.
     *
     * @param tx The transaction
     */
    protected void doNestedBegin(T tx) {
        throw nestedTxNotSupported();
    }

    /**
     * Alternative of the {@link #doCommit(InternalTransaction)} intended for a nested transaction.
     *
     * @param tx The transaction
     */
    protected void doNestedCommit(T tx) {
        throw nestedTxNotSupported();
    }

    /**
     * Alternative of the {@link #doRollback(InternalTransaction)} intended for a nested transaction.
     *
     * @param tx The transaction
     */
    protected void doNestedRollback(T tx) {
        throw nestedTxNotSupported();
    }

    /**
     * Determine the actual timeout to use for the given definition.
     * Will fall back to this manager's default timeout if the
     * transaction definition doesn't specify a non-default value.
     *
     * @param definition the transaction definition
     * @return the optional timeout to use
     * @see TransactionDefinition#getTimeout()
     */
    protected Optional<Duration> determineTimeout(TransactionDefinition definition) {
        return definition.getTimeout();
    }

    private ConnectionDefinition txConnectionDefinition(TransactionDefinition definition) {
        return getConnectionDefinition(definition);
    }

    private IllegalTransactionStateException newMandatoryTx() {
        return new IllegalTransactionStateException("No existing transaction found for transaction marked with propagation 'mandatory'");
    }

    private NestedTransactionNotSupportedException nestedTxNotSupported() {
        return new NestedTransactionNotSupportedException("Transaction manager does not allow nested transactions");
    }

    /**
     * Do suspend the transaction.
     *
     * @param transaction The transaction
     */
    protected void doSuspend(T transaction) {
    }

    /**
     * Do resume the transaction.
     *
     * @param transaction The transaction
     */
    protected void doResume(T transaction) {
    }

    private <R extends @Nullable Object> R executeTransactional(T transaction, TransactionCallback<C, R> callback, TransactionDefinition definition) {
        R result;
        try {
            if (logger.isDebugEnabled()) {
                logger.debug("Executing in a transaction with a definition [{}]", definition);
            }
            result = callback.apply(transaction);
        } catch (Throwable e) {
            OracleTransactionPriorityException priorityException = toOracleTransactionPriorityException(transaction, e);
            // Oracle requires a rollback acknowledgement after a priority rollback,
            // even when the transaction definition otherwise opts out of rollback.
            if (priorityException != null) {
                rollbackAfterPriorityFailure(transaction, priorityException);
                throw priorityException;
            }
            if (definition.rollbackOn(e)) {
                rollbackInternal(transaction, e);
            } else {
                commitInternal(transaction);
            }
            throw e;
        }
        try {
            commitInternal(transaction);
        } catch (Exception e) {
            OracleTransactionPriorityException priorityException = toOracleTransactionPriorityException(transaction, e);
            if (priorityException != null) {
                throw priorityException;
            }
            throw e;
        }
        return result;
    }

    /**
     * Converts a failure of the work of a transaction of this manager that represents an Oracle priority rollback,
     * using the vendor-aware detection of {@link #isOracleTransactionPriorityRollback(InternalTransaction, Throwable)}.
     * Oracle requires the transaction to be rolled back after such a failure, whatever the rollback rules of its definition.
     *
     * @param status    The status of a transaction of this manager
     * @param throwable The failure
     * @return The priority rollback failure, or {@code null} if the failure isn't an Oracle priority rollback
     * @since 5.3.0
     */
    @Internal
    @Nullable
    public final OracleTransactionPriorityException findOracleTransactionPriorityRollback(@NonNull TransactionStatus<C> status,
                                                                                         @NonNull Throwable throwable) {
        return toOracleTransactionPriorityException((T) status, throwable);
    }

    @Nullable
    private OracleTransactionPriorityException toOracleTransactionPriorityException(T transaction, Throwable exception) {
        if (exception instanceof OracleTransactionPriorityException priorityException) {
            return priorityException;
        }
        if (isOracleTransactionPriorityRollback(transaction, exception)) {
            return new OracleTransactionPriorityException(
                "Oracle rolled back this transaction because it blocked a higher-priority transaction",
                exception
            );
        }
        return null;
    }

    private void rollbackAfterPriorityFailure(T transaction,
                                              OracleTransactionPriorityException priorityException) {
        try {
            rollbackInternal(transaction);
        } catch (RuntimeException | Error rollbackFailure) {
            logger.warn("Rollback after Oracle priority transaction failure also failed", rollbackFailure);
            if (!priorityException.equals(rollbackFailure)) {
                priorityException.addSuppressed(rollbackFailure);
            }
        }
    }

    /**
     * Determines whether an error represents an Oracle priority rollback for the
     * current transaction. Vendor-specific transaction managers can override this
     * method after validating their connection.
     *
     * @param transaction The transaction
     * @param throwable The transaction error
     * @return Whether the error represents an Oracle priority rollback
     */
    protected boolean isOracleTransactionPriorityRollback(@NonNull T transaction,
                                                          @NonNull Throwable throwable) {
        return false;
    }

    /**
     * Rollback a transaction whose {@link #doBegin(InternalTransaction)} failed after it was partially started,
     * before the connection state is restored. Implementations need to check whether the transaction was started.
     * The default implementation does nothing.
     *
     * @param tx The transaction
     * @since 5.3.0
     */
    protected void doRollbackAfterBeginFailure(T tx) {
        // The default begin is not partially started
    }

    private void begin(T transaction) {
        if (transaction.isNewTransaction()) {
            doBegin(transaction);
        } else if (transaction.isNestedTransaction()) {
            doNestedBegin(transaction);
        }
    }

    // Sonar java:S3776 -- the branching mirrors the commit state machine (rollback-only checks,
    // synchronization ordering, and the distinct recovery paths per exception type); the sequence
    // is only correct read as a whole.
    // Sonar java:S1181, java:S1141 -- errors must also trigger the final cleanup that restores the
    // connection state, and the cleanup wraps the existing nested commit/rollback handling.
    @SuppressWarnings({"java:S3776", "java:S1181", "java:S1141"})
    private void commitInternal(T tx) {
        if (tx.isCompleted()) {
            throw new IllegalTransactionStateException("Transaction is already completed - do not call commit or rollback more than once per transaction");
        }
        if (tx.isLocalRollbackOnly()) {
            rollbackInternal(tx);
            return;
        }
        if (tx.isGlobalRollbackOnly()) {
            rollbackInternal(tx);
            if (logger.isDebugEnabled()) {
                logger.debug("Global transaction is marked as rollback-only but transactional code requested commit");
            }
            throw new UnexpectedRollbackException("Transaction rolled back because it has been marked as rollback-only");
        }
        try {
            boolean beforeCompletionInvoked = false;

            try {
                tx.triggerBeforeCommit();
                tx.triggerBeforeCompletion();

                beforeCompletionInvoked = true;

                if (tx.isNewTransaction()) {
                    if (!tx.triggerResourceCommit()) {
                        doCommit(tx);
                    }
                } else if (tx.isNestedTransaction()) {
                    doNestedCommit(tx);
                }

            } catch (UnexpectedRollbackException ex) {
                // can only be caused by doCommit or doNestedCommit
                tx.triggerAfterCompletion(TransactionSynchronization.Status.ROLLED_BACK);
                throw ex;
            } catch (TransactionException ex) {
                // can only be caused by doCommit or doNestedCommit
                if (isRollbackOnCommitFailure()) {
                    doRollbackOnCommitException(tx, ex);
                } else {
                    tx.triggerAfterCompletion(TransactionSynchronization.Status.UNKNOWN);
                }
                throw ex;
            } catch (RuntimeException | Error ex) {
                if (!beforeCompletionInvoked) {
                    tx.triggerBeforeCompletion();
                }
                doRollbackOnCommitException(tx, ex);
                throw ex;
            }

            // Trigger afterCommit callbacks, with an exception thrown there
            // propagated to callers but the transaction still considered as committed.
            try {
                tx.triggerAfterCommit();
            } finally {
                tx.triggerAfterCompletion(TransactionSynchronization.Status.COMMITTED);
            }

        } catch (RuntimeException | Error e) {
            cleanupAfterCompletion(tx, e);
            throw e;
        }
        cleanupAfterCompletion(tx, null);
    }

    private void rollbackInternal(T tx) {
        rollbackInternal(tx, null);
    }

    // Sonar java:S1181, java:S1141 -- errors must also trigger the final cleanup that restores the
    // connection state, and the cleanup wraps the existing nested rollback handling.
    @SuppressWarnings({"java:S1181", "java:S1141"})
    private void rollbackInternal(T tx, @Nullable Throwable cause) {
        try {
            try {
                tx.triggerBeforeCompletion();
                if (tx.isNewTransaction()) {
                    doRollback(tx);
                } else if (tx.isNestedTransaction()) {
                    doNestedRollback(tx);
                } else {
                    tx.setRollbackOnly();
                }
            } catch (RuntimeException | Error ex) {
                tx.triggerAfterCompletion(TransactionSynchronization.Status.UNKNOWN);
                throw ex;
            }

            tx.triggerAfterCompletion(TransactionSynchronization.Status.ROLLED_BACK);
        } catch (RuntimeException | Error e) {
            cleanupAfterCompletion(tx, e);
            throw e;
        }
        cleanupAfterCompletion(tx, cause);
    }

    /**
     * Executes the final cleanup. A cleanup failure never replaces the outcome of the transaction:
     * it's added as suppressed to the failure, or logged if the transaction completed.
     *
     * @param tx      The transaction
     * @param failure The primary failure
     */
    // Sonar java:S1181 -- a cleanup error must not hide or change the transaction outcome
    @SuppressWarnings("java:S1181")
    private void cleanupAfterCompletion(T tx, @Nullable Throwable failure) {
        try {
            tx.cleanupAfterCompletion();
        } catch (RuntimeException | Error e) {
            if (failure == null) {
                logger.warn("Failed to restore the connection state after the transaction completed", e);
            } else if (!failure.equals(e)) {
                failure.addSuppressed(e);
            }
        }
    }

    private boolean isRollbackOnCommitFailure() {
        return true;
    }

    private void doRollbackOnCommitException(@NonNull T tx, @NonNull Throwable ex) throws TransactionException {
        try {
            if (logger.isDebugEnabled()) {
                logger.debug("Initiating transaction rollback after commit exception", ex);
            }
            // Mirror rollbackInternal's dispatch: nested transactions must roll back
            // to their savepoint (not the entire connection), and non-new/non-nested
            // transactions should only mark rollback-only on the outer transaction.
            if (tx.isNewTransaction()) {
                doRollback(tx);
            } else if (tx.isNestedTransaction()) {
                doNestedRollback(tx);
            } else {
                tx.setRollbackOnly();
            }
        } catch (RuntimeException | Error rbex) {
            logger.error("Rollback after commit exception also failed", rbex);
            // Keep the original commit failure as the primary signal and treat the
            // rollback failure as secondary; otherwise later cleanup on a broken
            // connection can hide the error that callers need to see.
            ex.addSuppressed(rbex);
            tx.triggerAfterCompletion(TransactionSynchronization.Status.UNKNOWN);
            return;
        }
        tx.triggerAfterCompletion(TransactionSynchronization.Status.ROLLED_BACK);
    }

    private void validateExistingTransaction(TransactionDefinition definition) {
        var mode = TransactionUtil.getOracleSessionlessMode(definition);
        if (mode != null) {
            throw new TransactionUsageException("Existing transaction found for Oracle sessionless transaction mode '" + mode
                + "'; a new transaction boundary is required");
        }
        if (definition.getPropagationBehavior() == TransactionDefinition.Propagation.NEVER) {
            throw new TransactionUsageException("Existing transaction found for transaction marked with propagation 'never'");
        }
    }

    private T createAndBeginOrCleanup(@NonNull TransactionDefinition definition, @NonNull ConnectionStatus<C> connectionStatus) {
        T transaction = createTransaction(definition, connectionStatus);
        bindToConnectionScope(transaction);
        beginOrCleanup(transaction);
        return transaction;
    }

    /**
     * Binds the connection synchronizations of a transaction executed in the scope of
     * {@link ConnectionOperations#execute(ConnectionDefinition, java.util.function.Function)} to the transaction.
     * They run when the transaction completes, before the scope completes the connection, and a failed begin whose
     * rollback also failed can discard them: restoring the auto-commit would commit the partially started transaction.
     * The scope releases the connection, so the transaction has nothing to release.
     *
     * @param transaction The transaction
     */
    private void bindToConnectionScope(T transaction) {
        transaction.bindConnectionSynchronizationsToTransaction(NO_RELEASE);
    }

    /**
     * Creates and begins a transaction owning a new connection. The connection state is restored
     * and the connection released when the transaction completes, or when the begin fails.
     *
     * @param definition       The transaction definition
     * @param connectionStatus The new connection status
     * @param release          The release of the connection
     * @return The transaction
     */
    // Sonar java:S1181 -- the connection needs to be released after any begin failure, errors included
    @SuppressWarnings("java:S1181")
    private T createAndBeginTransaction(@NonNull TransactionDefinition definition,
                                        @NonNull ConnectionStatus<C> connectionStatus,
                                        @NonNull Runnable release) {
        T transaction;
        try {
            transaction = createTransaction(definition, connectionStatus);
        } catch (RuntimeException | Error e) {
            runAfterBeginFailure(release, e);
            throw e;
        }
        transaction.bindConnectionSynchronizationsToTransaction(release);
        beginOrCleanup(transaction);
        return transaction;
    }

    private T createAndBeginTransactionOnExistingConnection(@NonNull TransactionDefinition definition,
                                                           @NonNull ConnectionStatus<C> connectionStatus) {
        T transaction = createTransaction(definition, connectionStatus);
        // The connection is owned by an outer scope: the connection state changed by the transaction
        // needs to be restored when the transaction completes, not when the outer scope completes
        transaction.bindConnectionSynchronizationsToTransaction();
        beginOrCleanup(transaction);
        return transaction;
    }

    // Sonar java:S1181 -- the connection state must be restored after any begin failure, errors included
    @SuppressWarnings("java:S1181")
    private void beginOrCleanup(T transaction) {
        try {
            begin(transaction);
        } catch (RuntimeException | Error e) {
            if (!rollbackAfterBeginFailure(transaction, e)) {
                // Restoring the auto-commit would commit the partially started transaction
                logger.warn("Not restoring the connection state of a transaction that failed to begin and to roll back");
                transaction.discardConnectionSynchronizations();
            }
            // Restores the connection state and releases a connection owned by the transaction
            cleanupAfterCompletion(transaction, e);
            throw e;
        }
    }

    /**
     * Rollback a partially started transaction after a begin failure.
     *
     * @param transaction The transaction
     * @param failure     The begin failure
     * @return true if the connection state can be restored
     */
    // Sonar java:S1181 -- the begin failure is the primary failure
    @SuppressWarnings("java:S1181")
    private boolean rollbackAfterBeginFailure(T transaction, Throwable failure) {
        if (!transaction.isNewTransaction()) {
            return true;
        }
        try {
            doRollbackAfterBeginFailure(transaction);
            return true;
        } catch (RuntimeException | Error rollbackException) {
            failure.addSuppressed(rollbackException);
            return false;
        }
    }

    // Sonar java:S1181 -- the begin failure is the primary failure
    @SuppressWarnings("java:S1181")
    private static void runAfterBeginFailure(Runnable runnable, Throwable failure) {
        try {
            runnable.run();
        } catch (RuntimeException | Error e) {
            failure.addSuppressed(e);
        }
    }

    private T createTransaction(@NonNull TransactionDefinition definition, @NonNull ConnectionStatus<C> connectionStatus) {
        return switch (definition.getPropagationBehavior()) {
            case REQUIRED, REQUIRES_NEW, NESTED ->
                createNewTransactionStatus(connectionStatus, definition); // Nested propagation applies only for the existing TX
            case SUPPORTS, NOT_SUPPORTED, NEVER ->
                createNoTxTransactionStatus(connectionStatus, definition);
            case MANDATORY -> throw newMandatoryTx();
        };
    }

    @Override
    public void commit(TransactionStatus<C> status) throws TransactionException {
        if (logger.isDebugEnabled()) {
            logger.debug("Committing transaction status [{}]", status);
        }
        T transaction = (T) status;
        try {
            commitInternal(transaction);
        } catch (Exception e) {
            OracleTransactionPriorityException priorityException = toOracleTransactionPriorityException(transaction, e);
            if (priorityException != null) {
                throw priorityException;
            }
            throw e;
        }
    }

    @Override
    public void rollback(TransactionStatus<C> status) throws TransactionException {
        if (logger.isDebugEnabled()) {
            logger.debug("Rolling back transaction status [{}]", status);
        }
        rollbackInternal((T) status);
    }
    /**
     * Resumes a suspended transaction once: after the completion of the new transaction,
     * or after a failure that prevented the new transaction from completing.
     */
    private final class ResumeOnce implements Runnable {

        private final T suspended;
        private boolean resumed;

        private ResumeOnce(T suspended) {
            this.suspended = suspended;
        }

        @Override
        public void run() {
            if (!resumed) {
                resumed = true;
                doResume(suspended);
            }
        }
    }
}
