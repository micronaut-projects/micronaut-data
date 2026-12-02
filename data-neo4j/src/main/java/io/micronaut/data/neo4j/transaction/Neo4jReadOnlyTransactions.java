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

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.DefaultConnectionDefinition;
import io.micronaut.transaction.TransactionDefinition;
import org.jspecify.annotations.Nullable;
import org.neo4j.driver.exceptions.TransientException;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Opens the session of a read-only transaction in read access mode. The access mode of the Neo4j driver belongs to
 * the session rather than the transaction, so the connection of a read-only transaction is a read-only connection.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class Neo4jReadOnlyTransactions {

    private Neo4jReadOnlyTransactions() {
    }

    /**
     * @param definition The transaction definition
     * @return The definition of the connection the transaction opens, read-only for a read-only transaction
     */
    static ConnectionDefinition connectionDefinition(TransactionDefinition definition) {
        ConnectionDefinition connection = definition.getConnectionDefinition();
        if (!isReadOnly(definition) || connection.isReadOnly().orElse(false)) {
            return connection;
        }
        return new DefaultConnectionDefinition(connection.getName(), connection.getPropagationBehavior(),
            connection.getTimeout().orElse(null), true, connection.getAnnotationMetadata());
    }

    /**
     * @param definition The transaction definition
     * @return The definition itself, or for a read-only transaction one whose connection is read-only
     */
    static TransactionDefinition withReadOnlyConnection(TransactionDefinition definition) {
        if (!isReadOnly(definition) || definition instanceof ReadOnlyConnectionTransactionDefinition) {
            return definition;
        }
        return new ReadOnlyConnectionTransactionDefinition(definition, connectionDefinition(definition));
    }

    private static boolean isReadOnly(TransactionDefinition definition) {
        return definition.isReadOnly().orElse(false);
    }

    /**
     * @param error An error thrown while running a transaction
     * @return Whether the error or any of its causes is a Neo4j {@link TransientException}
     */
    static boolean isTransient(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof TransientException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * A transaction definition that differs from the one it wraps only by its read-only connection.
     *
     * @param delegate   The definition
     * @param connection The read-only connection definition
     */
    private record ReadOnlyConnectionTransactionDefinition(TransactionDefinition delegate,
                                                           ConnectionDefinition connection) implements TransactionDefinition {

        @Override
        public Propagation getPropagationBehavior() {
            return delegate.getPropagationBehavior();
        }

        @Override
        public Optional<Isolation> getIsolationLevel() {
            return delegate.getIsolationLevel();
        }

        @Override
        public Optional<Duration> getTimeout() {
            return delegate.getTimeout();
        }

        @Override
        public Optional<Boolean> isReadOnly() {
            return delegate.isReadOnly();
        }

        @Override
        public @Nullable String getName() {
            return delegate.getName();
        }

        @Override
        public Collection<Class<? extends Throwable>> getRollbackOn() {
            return delegate.getRollbackOn();
        }

        @Override
        public Collection<Class<? extends Throwable>> getDontRollbackOn() {
            return delegate.getDontRollbackOn();
        }

        @Override
        public Map<String, Object> getProperties() {
            return delegate.getProperties();
        }

        @Override
        public boolean rollbackOn(Throwable e) {
            return delegate.rollbackOn(e);
        }

        @Override
        public ConnectionDefinition getConnectionDefinition() {
            return connection;
        }
    }
}
