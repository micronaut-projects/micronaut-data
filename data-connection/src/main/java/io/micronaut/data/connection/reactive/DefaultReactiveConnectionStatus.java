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
package io.micronaut.data.connection.reactive;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.order.OrderUtil;
import io.micronaut.core.order.Ordered;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionSynchronization;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The default reactive connection status.
 *
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 4.2.0
 */
@Internal
public final class DefaultReactiveConnectionStatus<C> implements ReactiveConnectionStatus<C> {

    /**
     * The key of the Reactor context of a completion registered with {@link #addCompletingScope(Publisher)}: the scopes
     * it starts on the connection don't wait for it.
     *
     * @since 5.3.0
     */
    @Internal
    public static final String COMPLETING_SCOPE = "io.micronaut.data.connection.reactive.COMPLETING_SCOPE";

    private static final Mono<Void> EMPTY = Mono.empty();

    private final C connection;
    private final ConnectionDefinition definition;
    private final ReactorConnectionOperations<C> connectionOperations;
    private final boolean isNew;
    @Nullable
    private final Executor executor;
    @Nullable
    private final Scheduler scheduler;

    @Nullable
    private List<ReactiveConnectionSynchronization> connectionSynchronizations;
    // The completions of the scopes on this connection that ended before their completion finished, such as a cancelled
    // transaction: the next scope that reuses the connection, and the close of the connection, wait for them
    private final Queue<Mono<Void>> completingScopes = new ConcurrentLinkedQueue<>();

    public DefaultReactiveConnectionStatus(C connection, ConnectionDefinition definition, ReactorConnectionOperations<C> connectionOperations, boolean isNew) {
        this(connection, definition, connectionOperations, isNew, null);
    }

    /**
     * @param connection           The connection
     * @param definition           The connection definition
     * @param connectionOperations The connection operations
     * @param isNew                Whether the connection was opened for this status
     * @param executor             The executor the connection must be used on, if it is bound to a thread
     * @since 5.3.0
     */
    @Internal
    public DefaultReactiveConnectionStatus(C connection,
                                           ConnectionDefinition definition,
                                           ReactorConnectionOperations<C> connectionOperations,
                                           boolean isNew,
                                           @Nullable Executor executor) {
        this.connection = connection;
        this.definition = definition;
        this.connectionOperations = connectionOperations;
        this.isNew = isNew;
        this.executor = executor;
        this.scheduler = executor == null ? null : Schedulers.fromExecutor(executor);
    }

    /**
     * @return The executor the connection must be used on, or {@code null} if it can be used from any thread
     * @since 5.3.0
     */
    @Internal
    @Nullable
    public Executor getExecutor() {
        return executor;
    }

    /**
     * @return The scheduler of the connection's executor, or {@code null} if it can be used from any thread
     * @since 5.3.0
     */
    @Internal
    @Nullable
    public Scheduler getScheduler() {
        return scheduler;
    }

    /**
     * Run the work on the connection's executor, if it has one.
     *
     * @param work The work
     * @param <T>  The result type
     * @return The result
     * @since 5.3.0
     */
    @Internal
    public <T> Mono<T> onConnectionExecutor(Supplier<? extends Mono<T>> work) {
        Mono<T> mono = Mono.defer(work);
        return scheduler == null ? mono : mono.subscribeOn(scheduler);
    }

    /**
     * Run the work on the connection's executor, if it has one.
     *
     * @param work The work
     * @param <T>  The result type
     * @return The result
     * @since 5.3.0
     */
    @Internal
    public <T> Flux<T> onConnectionExecutorFlux(Supplier<? extends Flux<T>> work) {
        Flux<T> flux = Flux.defer(work);
        // Only the subscription needs the connection's thread, not the subscriber's requests
        return scheduler == null ? flux : flux.subscribeOn(scheduler, false);
    }

    /**
     * Registers the completion of a scope on this connection that ended before its completion finished, such as
     * a transaction cancelled by its subscriber, whose commit still runs. The scopes that reuse the connection next
     * start, and the connection is closed, once the completion has finished. A failure of the completion is ignored
     * here: it is the scope's to report. A completion that is already running should have {@link #COMPLETING_SCOPE} in
     * its context, so that the scopes it starts on the connection don't wait for it.
     *
     * @param completion The completion
     * @since 5.3.0
     */
    @Internal
    public void addCompletingScope(Publisher<Void> completion) {
        AtomicReference<Mono<Void>> self = new AtomicReference<>();
        Mono<Void> completed = Mono.from(completion)
            .onErrorResume(e -> Mono.empty())
            .contextWrite(context -> context.put(COMPLETING_SCOPE, Boolean.TRUE))
            // Removed before the waiters are signalled, so that they don't wait for it again
            .doOnTerminate(() -> completingScopes.remove(self.get()))
            .cache();
        self.set(completed);
        completingScopes.add(completed);
        completed.subscribe();
    }

    /**
     * @return A publisher that completes once the completions registered with {@link #addCompletingScope(Publisher)} have finished
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> awaitCompletingScopes() {
        return Mono.defer(() -> {
            List<Mono<Void>> pending = List.copyOf(completingScopes);
            // A completion may register another one
            return pending.isEmpty() ? EMPTY : Mono.when(pending).then(awaitCompletingScopes());
        });
    }

    int completingScopeCount() {
        return completingScopes.size();
    }

    public boolean isConnectionOf(ReactorConnectionOperations<C> connectionOperations) {
        return this.connectionOperations == connectionOperations;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @Override
    public C getConnection() {
        return connection;
    }

    @Override
    public ConnectionDefinition getDefinition() {
        return definition;
    }

    @Override
    public void registerSynchronization(ConnectionSynchronization synchronization) {
        registerReactiveSynchronization(new SynchronousConnectionSynchronization(synchronization));
    }

    @Override
    public void registerReactiveSynchronization(ReactiveConnectionSynchronization synchronization) {
        if (connectionSynchronizations == null) {
            connectionSynchronizations = new ArrayList<>(5);
        }
        connectionSynchronizations.add(synchronization);
        OrderUtil.sort(connectionSynchronizations);
    }

    private Publisher<Void> forEachSynchronizations(Function<ReactiveConnectionSynchronization, Publisher<Void>> consumer) {
        if (connectionSynchronizations == null) {
            return Mono.empty();
        }
        Mono<Void> chain = Mono.empty();
        List<Throwable> exceptions = new ArrayList<>(connectionSynchronizations.size());
        ListIterator<ReactiveConnectionSynchronization> listIterator = connectionSynchronizations.listIterator(connectionSynchronizations.size());
        while (listIterator.hasPrevious()) {
            try {
                Publisher<Void> next = consumer.apply(listIterator.previous());
                Mono<Void> wrapped = next == EMPTY ? Mono.empty() : Mono.from(next).onErrorResume(e -> {
                    exceptions.add(e);
                    return Mono.empty();
                });
                chain = chain.then(wrapped);
            } catch (Exception e) {
                exceptions.add(e);
            }
        }
        if (!exceptions.isEmpty()) {
            if (exceptions.size() == 1) {
                return chain.then(Mono.error(exceptions.get(0)));
            }
            IllegalStateException e = new IllegalStateException("Error executing connection synchronizations", exceptions.get(0));
            for (int i = 1; i < exceptions.size(); i++) {
                e.addSuppressed(exceptions.get(i));
            }
            return chain.then(Mono.error(e));
        }
        return chain;
    }

    // The synchronizations are invoked once the completing scopes have finished

    public Publisher<Void> onComplete(Supplier<Publisher<Void>> closeConnection) {
        return awaitCompletingScopes().then(Mono.defer(() -> finallyBlock(onComplete(), null, throwable -> finallyComplete(throwable, closeConnection))));
    }

    public Publisher<Void> onError(Throwable outterThrowable, Supplier<Publisher<Void>> closeConnection) {
        return awaitCompletingScopes().then(Mono.defer(() -> finallyBlock(onError(outterThrowable), outterThrowable, throwable -> finallyComplete(throwable, closeConnection))));
    }

    public Publisher<Void> onCancel(Supplier<Publisher<Void>> closeConnection) {
        return awaitCompletingScopes().then(Mono.defer(() -> finallyBlock(onCancel(), null, throwable -> finallyComplete(throwable, closeConnection))));
    }

    private Mono<Void> finallyComplete(@Nullable Throwable outterThrowable, Supplier<Publisher<Void>> closeConnection) {
        return finallyBlock(beforeClosed(), outterThrowable, throwable -> finallyBeforeClosed(throwable, closeConnection));
    }

    private Mono<Void> finallyBeforeClosed(@Nullable Throwable outterThrowable, Supplier<Publisher<Void>> closeConnection) {
        return finallyBlock(closeConnection.get(), outterThrowable, this::finallyClose);
    }

    private Mono<Void> finallyClose(@Nullable Throwable outterThrowable) {
        Mono<Void> next;
        if (isNew) {
            next = Mono.from(afterClosed());
        } else {
            next = Mono.empty();
        }
        if (outterThrowable != null) {
            next = next.then(Mono.error(outterThrowable));
        }
        return next;
    }

    private static Mono<Void> finallyBlock(Publisher<Void> resource, @Nullable Throwable outterThrowable, Function<@Nullable Throwable, Mono<Void>> doFinally) {
        return Mono.from(resource)
            .map(ignore -> Optional.<Throwable>empty())
            .onErrorResume(throwable -> Mono.just(Optional.of(throwable)))
            .switchIfEmpty(Mono.just(Optional.empty()))
            .flatMap(optionalThrowable -> {
                Throwable throwable = optionalThrowable.orElse(null);
                if (throwable != null) {
                    if (outterThrowable != null) {
                        throwable.addSuppressed(outterThrowable);
                    }
                    return doFinally.apply(throwable).then(Mono.error(throwable));
                } else {
                    return doFinally.apply(null);
                }
            });
    }

    private Publisher<Void> onComplete() {
        return forEachSynchronizations(ReactiveConnectionSynchronization::onComplete);
    }

    private Publisher<Void> onError(Throwable throwable) {
        return forEachSynchronizations(reactiveConnectionSynchronization -> reactiveConnectionSynchronization.onError(throwable));
    }

    private Publisher<Void> onCancel() {
        return forEachSynchronizations(ReactiveConnectionSynchronization::onCancel);
    }

    private Publisher<Void> beforeClosed() {
        if (isNew) {
            return forEachSynchronizations(ReactiveConnectionSynchronization::onClose);
        }
        return Mono.empty();
    }

    private Publisher<Void> afterClosed() {
        if (isNew) {
            return forEachSynchronizations(ReactiveConnectionSynchronization::afterClose);
        }
        return Mono.empty();
    }

    /**
     * Adapts a {@link ConnectionSynchronization}, keeping its order.
     *
     * @param synchronization The synchronization
     */
    private record SynchronousConnectionSynchronization(
        ConnectionSynchronization synchronization) implements ReactiveConnectionSynchronization, Ordered {

        @Override
        public Publisher<Void> onComplete() {
            return Mono.defer(() -> {
                synchronization.executionComplete();
                return Mono.empty();
            });
        }

        @Override
        public Publisher<Void> onClose() {
            return Mono.defer(() -> {
                synchronization.beforeClosed();
                return Mono.empty();
            });
        }

        @Override
        public Publisher<Void> afterClose() {
            return Mono.defer(() -> {
                synchronization.afterClosed();
                return Mono.empty();
            });
        }

        @Override
        public int getOrder() {
            return synchronization.getOrder();
        }
    }
}
