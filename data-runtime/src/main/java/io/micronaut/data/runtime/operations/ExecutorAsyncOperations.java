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
package io.micronaut.data.runtime.operations;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.NonNull;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.util.ArgumentUtils;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.runtime.DeleteBatchOperation;
import io.micronaut.data.model.runtime.DeleteOperation;
import io.micronaut.data.model.runtime.DeleteReturningBatchOperation;
import io.micronaut.data.model.runtime.DeleteReturningOperation;
import io.micronaut.data.model.runtime.InsertBatchOperation;
import io.micronaut.data.model.runtime.InsertOperation;
import io.micronaut.data.model.runtime.PagedQuery;
import io.micronaut.data.model.runtime.PreparedQuery;
import io.micronaut.data.model.runtime.UpdateBatchOperation;
import io.micronaut.data.model.runtime.UpdateOperation;
import io.micronaut.data.operations.DeleteReturningRepositoryOperations;
import io.micronaut.data.operations.RepositoryOperations;
import io.micronaut.data.operations.async.AsyncRepositoryOperations;
import io.micronaut.data.operations.async.DeleteReturningAsyncRepositoryOperations;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * An implementation of {@link AsyncRepositoryOperations} that delegates to a blocking operations and specified {@link Executor}.
 * This can be used in absence of true asynchronous support at the driver level.
 *
 * <p>If a backing implementation provides a async API then the backing implementation should not use this class and instead directly implement the {@link AsyncRepositoryOperations} interface.</p>
 *
 * @author graemerocher
 * @since 1.0.0
 */
public class ExecutorAsyncOperations implements DeleteReturningAsyncRepositoryOperations {

    private final RepositoryOperations datastore;
    private final Executor executor;

    /**
     * Default constructor.
     *
     * @param operations The target operations
     * @param executor   The executor to use.
     */
    public ExecutorAsyncOperations(@NonNull RepositoryOperations operations, @NonNull Executor executor) {
        ArgumentUtils.requireNonNull("operations", operations);
        ArgumentUtils.requireNonNull("executor", executor);
        this.datastore = operations;
        this.executor = executor;
    }

    @Internal
    final <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier) {
        CompletableFuture<T> cf = new CompletableFuture<>();
        PropagatedContext propagatedContext = PropagatedContext.getOrEmpty();
        CompletableFuture.supplyAsync(PropagatedContext.wrapCurrent(supplier), executor).whenComplete((value, throwable) -> {
            propagatedContext.propagate(() -> {
                if (throwable != null) {
                    cf.completeExceptionally(throwable);
                } else {
                    cf.complete(value);
                }
                return null;
            });
        });
        return cf;
    }

    @Override
    public Executor getExecutor() {
        return executor;
    }

    @NonNull
    @Override
    public <T> CompletableFuture<T> findOne(@NonNull Class<T> type, @NonNull Object id) {
        return supplyAsync(() -> datastore.findOne(type, id)
        );
    }

    @Override
    public <T> CompletableFuture<Boolean> exists(@NonNull PreparedQuery<T, Boolean> preparedQuery) {
        return supplyAsync(() -> datastore.exists(preparedQuery));
    }

    @NonNull
    @Override
    public <T, R> CompletableFuture<R> findOne(@NonNull PreparedQuery<T, R> preparedQuery) {
        return supplyAsync(() -> datastore.findOne(preparedQuery));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<T> findOptional(@NonNull Class<T> type, @NonNull Object id) {
        return supplyAsync(() -> datastore.findOne(type, id));
    }

    @NonNull
    @Override
    public <T, R> CompletableFuture<R> findOptional(@NonNull PreparedQuery<T, R> preparedQuery) {
        return supplyAsync(() -> datastore.findOne(preparedQuery));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<Iterable<T>> findAll(@NonNull PagedQuery<T> pagedQuery) {
        return supplyAsync(() -> datastore.findAll(pagedQuery));
    }

    @Override
    public <T> CompletableFuture<Long> count(@NonNull PagedQuery<T> pagedQuery) {
        return supplyAsync(() -> datastore.count(pagedQuery));
    }

    @NonNull
    @Override
    public <T, R> CompletableFuture<Iterable<R>> findAll(@NonNull PreparedQuery<T, R> preparedQuery) {
        return supplyAsync(() -> datastore.findAll(preparedQuery));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<T> persist(@NonNull InsertOperation<T> entity) {
        return supplyAsync(() -> datastore.persist(entity));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<T> update(@NonNull UpdateOperation<T> operation) {
        return supplyAsync(() -> datastore.update(operation));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<Iterable<T>> updateAll(@NonNull UpdateBatchOperation<T> operation) {
        return supplyAsync(() -> datastore.updateAll(operation));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<Number> delete(@NonNull DeleteOperation<T> operation) {
        return supplyAsync(() -> datastore.delete(operation));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<Iterable<T>> persistAll(@NonNull InsertBatchOperation<T> operation) {
        return supplyAsync(() -> datastore.persistAll(operation));
    }

    @NonNull
    @Override
    public CompletableFuture<Number> executeUpdate(@NonNull PreparedQuery<?, Number> preparedQuery) {
        return supplyAsync(() -> datastore.executeUpdate(preparedQuery).orElse(0));
    }

    @Override
    public <R> CompletableFuture<List<R>> execute(PreparedQuery<?, R> preparedQuery) {
        return supplyAsync(() -> datastore.execute(preparedQuery));
    }

    @Override
    public <E, R> CompletableFuture<R> deleteReturning(DeleteReturningOperation<E, R> operation) {
        return supplyAsync(() -> deleteReturningOperations("deleteReturning").deleteReturning(operation));
    }

    @Override
    public <E, R> CompletableFuture<List<R>> deleteAllReturning(DeleteReturningBatchOperation<E, R> operation) {
        return supplyAsync(() -> deleteReturningOperations("deleteAllReturning").deleteAllReturning(operation));
    }

    private DeleteReturningRepositoryOperations deleteReturningOperations(String method) {
        if (datastore instanceof DeleteReturningRepositoryOperations deleteReturningOperations) {
            return deleteReturningOperations;
        }
        throw new DataAccessException("Current repository: " + datastore.getClass() + " doesn't support method '" + method + "'!");
    }

    @Override
    public CompletionStage<Number> executeDelete(PreparedQuery<?, Number> preparedQuery) {
        return supplyAsync(() -> datastore.executeDelete(preparedQuery).orElse(0));
    }

    @NonNull
    @Override
    public <T> CompletableFuture<Number> deleteAll(@NonNull DeleteBatchOperation<T> operation) {
        return supplyAsync(() -> datastore.deleteAll(operation).orElse(0));
    }

    @Override
    public <R> CompletableFuture<Page<R>> findPage(@NonNull PagedQuery<R> pagedQuery) {
        return supplyAsync(() -> datastore.findPage(pagedQuery));
    }
}
