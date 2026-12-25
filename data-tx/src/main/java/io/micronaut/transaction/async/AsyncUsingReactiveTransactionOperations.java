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
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.reactive.ReactiveTransactionStatus;
import io.micronaut.transaction.reactive.ReactorReactiveTransactionOperations;
import io.micronaut.transaction.support.AbstractReactorTransactionOperations;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscription;
import reactor.core.CoreSubscriber;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Implementation of the asynchronous transaction manager using a reactive transaction manager.
 *
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 3.5.0
 */
@Internal
public final class AsyncUsingReactiveTransactionOperations<C> implements AsyncTransactionOperations<C> {

    private final ReactorReactiveTransactionOperations<C> reactiveTransactionOperations;
    private final boolean cancelTransaction;

    public AsyncUsingReactiveTransactionOperations(ReactorReactiveTransactionOperations<C> reactiveTransactionOperations) {
        this(reactiveTransactionOperations, false);
    }

    /**
     * @param reactiveTransactionOperations The reactive transaction operations
     * @param cancelTransaction             Whether cancelling the returned future cancels the transaction. Only for
     *                                      operations that roll a cancelled transaction back: others commit what it
     *                                      wrote so far, and there the method is left to finish.
     */
    public AsyncUsingReactiveTransactionOperations(ReactorReactiveTransactionOperations<C> reactiveTransactionOperations,
                                                   boolean cancelTransaction) {
        this.reactiveTransactionOperations = reactiveTransactionOperations;
        this.cancelTransaction = cancelTransaction;
    }

    @Override
    public boolean managesTransaction(AsyncTransactionStatus<C> transactionStatus) {
        if (transactionStatus instanceof DefaultAsyncTransactionStatus<C> status) {
            return status.asyncTransactionOperations == this;
        }
        return false;
    }

    @Override
    public Optional<? extends AsyncTransactionStatus<?>> findTransactionStatus() {
        return Optional.ofNullable(
            reactiveTransactionOperations.getTransactionStatus(
                ReactorPropagation.addPropagatedContext(Context.empty(), PropagatedContext.getOrEmpty())
            )
        ).map(status -> new DefaultAsyncTransactionStatus<>(status, this));
    }

    @Override
    public <T extends @Nullable Object> CompletionStage<T> withTransaction(TransactionDefinition definition,
                                                                          Function<AsyncTransactionStatus<C>, CompletionStage<T>> handler) {
        Mono<T> result = Mono.fromDirect(reactiveTransactionOperations.withTransaction(definition, status -> {
            Mono<T> work = Mono.deferContextual(contextView -> Mono.fromCompletionStage(() -> {
                DefaultAsyncTransactionStatus<C> asyncStatus = new DefaultAsyncTransactionStatus<>(status, this);
                PropagatedContext propagatedContext = ReactorPropagation.findPropagatedContext(contextView).orElseGet(PropagatedContext::getOrEmpty);
                return asyncStatus.propagate(propagatedContext, () -> handler.apply(asyncStatus));
            }));
            // A cancelled method that joined a transaction leaves it to the method that began it, which must not commit
            return cancelTransaction ? work.doOnCancel(() -> cancelled(status)) : work;
        }));
        return onCompleteCompleteFuture(result, cancelTransaction);
    }

    private void cancelled(ReactiveTransactionStatus<C> status) {
        if (reactiveTransactionOperations instanceof AbstractReactorTransactionOperations<C> operations) {
            // the method that began it is told that it was rolled back
            operations.joinedScopeCancelled(status);
        } else {
            status.setRollbackOnly();
        }
    }

    private static <T extends @Nullable Object> CompletableFuture<T> onCompleteCompleteFuture(Publisher<T> publisher, boolean cancelPublisher) {
        PropagatedContext propagatedContext = PropagatedContext.getOrEmpty();
        CancellingFuture<T> completableFuture = new CancellingFuture<>();
        publisher.subscribe(new CoreSubscriber<>() {

            @Nullable
            private T result;

            @NonNull
            @Override
            public Context currentContext() {
                return ReactorPropagation.addPropagatedContext(Context.empty(), propagatedContext);
            }

            @Override
            public void onSubscribe(Subscription s) {
                if (cancelPublisher) {
                    completableFuture.subscription.set(s);
                }
                s.request(1);
            }

            @Override
            public void onNext(T t) {
                result = t;
            }

            @Override
            public void onError(Throwable t) {
                completableFuture.subscription.set(null);
                propagatedContext.propagate(() -> completableFuture.completeExceptionally(t));
            }

            @Override
            public void onComplete() {
                completableFuture.subscription.set(null);
                propagatedContext.propagate(() -> completableFuture.complete(result));
            }
        });
        return completableFuture;
    }

    /**
     * Cancels the subscription before it is cancelled itself: what is chained to it could let the method go on, and
     * runs after that, also if it is cancelled by several callers at once.
     *
     * @param <T> The result type
     */
    private static final class CancellingFuture<T extends @Nullable Object> extends CompletableFuture<T> {

        private final ReentrantLock cancelling = new ReentrantLock();
        private final AtomicReference<@Nullable Subscription> subscription = new AtomicReference<>();

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            // another caller waits here until the subscription is cancelled
            cancelling.lock();
            try {
                Subscription current = isDone() ? null : subscription.getAndSet(null);
                if (current != null) {
                    current.cancel();
                }
            } finally {
                cancelling.unlock();
            }
            return super.cancel(mayInterruptIfRunning);
        }
    }

    private record DefaultAsyncTransactionStatus<T>(
        ReactiveTransactionStatus<T> status,
        AsyncTransactionOperations<T> asyncTransactionOperations) implements AsyncTransactionStatus<T> {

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
