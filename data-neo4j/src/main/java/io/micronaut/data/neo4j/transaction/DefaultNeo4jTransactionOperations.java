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
package io.micronaut.data.neo4j.transaction;

import io.micronaut.context.annotation.Parameter;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.data.connection.SynchronousConnectionManager;
import io.micronaut.data.neo4j.session.Neo4jDriverRegistration;
import io.micronaut.data.neo4j.session.Neo4jConnection;
import io.micronaut.data.neo4j.session.Neo4jGraphConfiguration;
import io.micronaut.transaction.SynchronousTransactionManager;
import io.micronaut.transaction.TransactionCallback;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.TransactionStatus;
import io.micronaut.transaction.exceptions.NoTransactionException;
import io.micronaut.transaction.exceptions.TransactionException;
import io.micronaut.transaction.exceptions.TransactionUsageException;
import io.micronaut.transaction.impl.DefaultTransactionStatus;
import io.micronaut.transaction.support.AbstractDefaultTransactionOperations;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.neo4j.driver.Transaction;
import org.neo4j.driver.TransactionConfig;

import java.time.Duration;
import java.util.Optional;

/**
 * Runs Neo4j transactions in the session of the current connection, retrying top-level transactions that fail with a
 * {@link org.neo4j.driver.exceptions.TransientException}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@EachBean(Neo4jDriverRegistration.class)
@Internal
final class DefaultNeo4jTransactionOperations implements Neo4jTransactionOperations, SynchronousTransactionManager<Neo4jConnection> {

    private final ConnectionOperations<Neo4jConnection> connectionOperations;
    private final Delegate delegate;
    private final int maxRetries;
    private final Duration retryDelay;

    DefaultNeo4jTransactionOperations(ConnectionOperations<Neo4jConnection> connectionOperations,
                                      @Nullable SynchronousConnectionManager<Neo4jConnection> synchronousConnectionManager) {
        this(connectionOperations, synchronousConnectionManager, null);
    }

    @Inject
    DefaultNeo4jTransactionOperations(@Parameter ConnectionOperations<Neo4jConnection> connectionOperations,
                                      @Parameter @Nullable SynchronousConnectionManager<Neo4jConnection> synchronousConnectionManager,
                                      @Nullable Neo4jGraphConfiguration configuration) {
        this.connectionOperations = connectionOperations;
        this.delegate = new Delegate(connectionOperations, synchronousConnectionManager);
        this.maxRetries = configuration == null ? Neo4jGraphConfiguration.DEFAULT_MAX_TRANSACTION_RETRIES : configuration.getMaxTransactionRetries();
        this.retryDelay = configuration == null ? Neo4jGraphConfiguration.DEFAULT_TRANSACTION_RETRY_DELAY : configuration.getTransactionRetryDelay();
    }

    @Override
    public Neo4jConnection getConnection() {
        return connectionOperations.findConnectionStatus()
            .map(status -> status.getConnection())
            .filter(connection -> connection.getTransaction() != null && connection.getTransaction().isOpen())
            .orElseThrow(() -> new NoTransactionException("No active Neo4j transaction"));
    }

    @Override
    public boolean hasConnection() {
        return delegate.hasConnection();
    }

    @Override
    public Optional<TransactionStatus<Neo4jConnection>> findTransactionStatus() {
        return delegate.findTransactionStatus();
    }

    @Override
    public boolean managesTransaction(TransactionStatus<Neo4jConnection> transactionStatus) {
        return delegate.managesTransaction(transactionStatus);
    }

    @Override
    public TransactionStatus<Neo4jConnection> getTransaction(TransactionDefinition definition) throws TransactionException {
        return delegate.getTransaction(definition);
    }

    @Override
    public void commit(TransactionStatus<Neo4jConnection> status) throws TransactionException {
        delegate.commit((DefaultTransactionStatus<Neo4jConnection>) status);
    }

    @Override
    public void rollback(TransactionStatus<Neo4jConnection> status) throws TransactionException {
        delegate.rollback((DefaultTransactionStatus<Neo4jConnection>) status);
    }

    @Override
    public <R extends @Nullable Object> R execute(TransactionDefinition definition, TransactionCallback<Neo4jConnection, R> callback) {
        if (delegate.findTransactionStatus().isPresent() || maxRetries <= 0) {
            return delegate.execute(definition, callback);
        }
        int attempt = 0;
        while (true) {
            try {
                return delegate.execute(definition, callback);
            } catch (RuntimeException e) {
                if (!Neo4jReadOnlyTransactions.isTransient(e) || attempt >= maxRetries) {
                    throw e;
                }
                attempt++;
                sleepBeforeRetry(attempt, e);
            }
        }
    }

    private void sleepBeforeRetry(int attempt, RuntimeException original) {
        long delayMs = retryDelay.toMillis();
        if (delayMs <= 0) {
            return;
        }
        long waitMs = Math.min(delayMs * (1L << Math.min(attempt - 1, 10)), 5000L);
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw original;
        }
    }

    private final class Delegate extends AbstractDefaultTransactionOperations<Neo4jConnection> {

        Delegate(ConnectionOperations<Neo4jConnection> connectionOperations,
                 @Nullable SynchronousConnectionManager<Neo4jConnection> synchronousConnectionManager) {
            super(connectionOperations, synchronousConnectionManager);
        }

        @Override
        public Neo4jConnection getConnection() {
            return DefaultNeo4jTransactionOperations.this.getConnection();
        }

        @Override
        protected ConnectionDefinition getConnectionDefinition(TransactionDefinition transactionDefinition) {
            return Neo4jReadOnlyTransactions.connectionDefinition(transactionDefinition);
        }

        @Override
        protected void doBegin(DefaultTransactionStatus<Neo4jConnection> tx) {
            if (tx.getTransactionDefinition().getIsolationLevel().isPresent()) {
                // The driver has no isolation levels; refusing matches the reactive operations rather than ignoring the request.
                // Like JDBC, a call that joins an existing transaction is not begun here, so its definition is not checked
                throw new TransactionUsageException("Neo4j does not support setting the isolation level");
            }
            TransactionConfig.Builder config = TransactionConfig.builder();
            determineTimeout(tx.getTransactionDefinition()).ifPresent(config::withTimeout);
            tx.getConnection().setTransaction(tx.getConnection().getSession().beginTransaction(config.build()));
        }

        @Override
        protected void doCommit(DefaultTransactionStatus<Neo4jConnection> tx) {
            Transaction transaction = tx.getConnection().getTransaction();
            if (transaction != null) {
                try {
                    transaction.commit();
                } finally {
                    transaction.close();
                    tx.getConnection().setTransaction(null);
                }
            }
        }

        @Override
        protected void doRollback(DefaultTransactionStatus<Neo4jConnection> tx) {
            Transaction transaction = tx.getConnection().getTransaction();
            if (transaction != null) {
                try {
                    if (transaction.isOpen()) {
                        transaction.rollback();
                    }
                } finally {
                    transaction.close();
                    tx.getConnection().setTransaction(null);
                }
            }
        }
    }
}
