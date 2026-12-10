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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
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

    private static final Logger LOG = LoggerFactory.getLogger(DefaultReactiveConnectionStatus.class);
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

    // The scopes that reuse the connection, from when they acquire it until their completion has finished
    private final Queue<Mono<Void>> reusingScopes = new ConcurrentLinkedQueue<>();
    // The scopes that reuse the connection and were cancelled, until their completion has finished
    private final Queue<Mono<Void>> cancelledScopes = new ConcurrentLinkedQueue<>();
    // For the status that opened the connection: the scopes reusing it that run a transaction, in the order
    // they started it, until their completion has finished. Guarded by itself.
    private final List<DefaultReactiveConnectionStatus<C>> transactionalScopes = new ArrayList<>(1);

    // For a scope that reuses the connection: the status it reuses the connection of, and the end of the scope
    @Nullable
    private DefaultReactiveConnectionStatus<C> reusedFrom;
    private final Sinks.Empty<Void> scopeFinished = Sinks.empty();
    private final Mono<Void> scopeDone = scopeFinished.asMono();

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

    /**
     * Completes the connection after the work completed. A failure of a callback or of the close is signalled
     * once every callback has run and the connection has been closed.
     *
     * @param closeConnection The close of the connection
     * @return The publisher of the completion
     */
    public Publisher<Void> onComplete(Supplier<Publisher<Void>> closeConnection) {
        return Mono.defer(() -> {
            List<Throwable> failures = new ArrayList<>(1);
            return release(ReactiveConnectionSynchronization::onComplete, closeConnection, failures)
                .then(Mono.<Void>defer(() -> failures.isEmpty() ? EMPTY : Mono.error(combine(failures))));
        });
    }

    /**
     * Completes the connection after the work failed. The failure of the work stays the primary failure:
     * a failure of a callback or of the close is added to it as suppressed.
     *
     * @param workFailure     The failure of the work, signalled by the caller once the completion is done
     * @param closeConnection The close of the connection
     * @return The publisher of the completion
     */
    public Publisher<Void> onError(Throwable workFailure, Supplier<Publisher<Void>> closeConnection) {
        return Mono.defer(() -> {
            List<Throwable> failures = new ArrayList<>(1);
            return release(synchronization -> synchronization.onError(workFailure), closeConnection, failures)
                .then(Mono.<Void>fromRunnable(() -> {
                    for (Throwable failure : failures) {
                        if (failure != workFailure) {
                            workFailure.addSuppressed(failure);
                        }
                    }
                }));
        });
    }

    /**
     * Completes the connection after the work was cancelled. There is no subscriber left to signal
     * a failure of a callback or of the close to, so it is logged.
     *
     * @param closeConnection The close of the connection
     * @return The publisher of the completion
     */
    public Publisher<Void> onCancel(Supplier<Publisher<Void>> closeConnection) {
        return Mono.defer(() -> {
            List<Throwable> failures = new ArrayList<>(1);
            return release(ReactiveConnectionSynchronization::onCancel, closeConnection, failures)
                .then(Mono.<Void>fromRunnable(() -> {
                    if (!failures.isEmpty()) {
                        LOG.warn("Failed to complete the connection of a cancelled operation", combine(failures));
                    }
                }));
        });
    }

    /**
     * Creates the status of a scope that reuses the connection of this status. The scope is tracked from now
     * until its completion has finished, whether it completes, fails or is cancelled, and whenever its cancellation
     * arrives: this status waits for it before it releases or closes the connection.
     *
     * @param definition           The definition of the scope
     * @param connectionOperations The connection operations
     * @return The status of the scope
     * @since 5.3.0
     */
    @Internal
    public DefaultReactiveConnectionStatus<C> reuse(ConnectionDefinition definition, ReactorConnectionOperations<C> connectionOperations) {
        DefaultReactiveConnectionStatus<C> scope = new DefaultReactiveConnectionStatus<>(connection, definition, connectionOperations, false, executor);
        scope.reusedFrom = this;
        reusingScopes.add(scope.scopeDone);
        return scope;
    }

    /**
     * Runs the completion of a scope created with {@link #reuse(ConnectionDefinition, ReactorConnectionOperations)}
     * after its work completed or failed, and ends the scope once it has finished.
     *
     * @param completion The completion of the scope
     * @return The completion
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> completeReusingScope(Publisher<Void> completion) {
        // The completion can start scopes that reuse the connection from this scope, for example a synchronization
        // that runs a statement and cancels it: this scope ends once they have finished too
        Mono<Void> awaitScopesOfTheCompletion = awaitAll(reusingScopes);
        return Mono.defer(() -> Mono.from(completion))
            .onErrorResume(failure -> awaitScopesOfTheCompletion.then(Mono.error(failure)))
            .then(awaitScopesOfTheCompletion)
            .doFinally(signal -> endReusingScope());
    }

    /**
     * Runs the completion of a scope created with {@link #reuse(ConnectionDefinition, ReactorConnectionOperations)}
     * after it was cancelled. A cancelled scope isn't waited for by its subscriber, so its completion, for example
     * the commit or the rollback of its transaction, can still be using the connection: a scope that reuses
     * the connection afterwards waits for it before it starts.
     *
     * @param completion The completion of the scope
     * @return The completion
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> cancelReusingScope(Publisher<Void> completion) {
        return Mono.defer(() -> {
            if (reusedFrom != null) {
                reusedFrom.cancelledScopes.add(scopeDone);
            }
            return completeReusingScope(completion);
        });
    }

    private void endReusingScope() {
        if (reusedFrom != null) {
            reusedFrom.cancelledScopes.remove(scopeDone);
            reusedFrom.reusingScopes.remove(scopeDone);
            List<DefaultReactiveConnectionStatus<C>> transactional = root().transactionalScopes;
            synchronized (transactional) {
                transactional.remove(this);
            }
        }
        scopeFinished.tryEmitEmpty();
    }

    /**
     * Waits before a transaction starts on the connection of a scope that reuses it. A connection carries
     * one transaction at a time, but a scope isn't told that its subscriber no longer wants its results until
     * the cancellation reaches it, which can be scheduled: a scope that reused the connection before can still
     * have its transaction open, and commit or roll it back later, when the next scope has started its own.
     * The transaction of this scope therefore starts once every scope that started a transaction on the same
     * connection before it has finished its completion, its commit or rollback included.
     * <p>
     * Only transactions wait for one another: scopes that reuse the connection without a transaction, for example
     * repository operations combined with {@code zip} inside an enclosing connection scope, still run concurrently.
     * Two transactions on the same connection, which couldn't be correct concurrently, run one after the other.
     *
     * @return A publisher that completes when the transaction of this scope can start
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> awaitEarlierTransactions() {
        if (reusedFrom == null) {
            // The connection was opened for this scope
            return EMPTY;
        }
        return Mono.defer(() -> {
            List<DefaultReactiveConnectionStatus<C>> transactional = root().transactionalScopes;
            List<Mono<Void>> earlier = new ArrayList<>();
            synchronized (transactional) {
                for (DefaultReactiveConnectionStatus<C> scope : transactional) {
                    // A scope this scope runs in can't finish before this one
                    if (!isWithin(scope)) {
                        earlier.add(scope.scopeDone);
                    }
                }
                transactional.add(this);
            }
            return earlier.isEmpty() ? EMPTY : Mono.when(earlier);
        });
    }

    private DefaultReactiveConnectionStatus<C> root() {
        DefaultReactiveConnectionStatus<C> root = this;
        while (root.reusedFrom != null) {
            root = root.reusedFrom;
        }
        return root;
    }

    private boolean isWithin(DefaultReactiveConnectionStatus<C> scope) {
        for (DefaultReactiveConnectionStatus<C> current = reusedFrom; current != null; current = current.reusedFrom) {
            if (current == scope) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return A publisher that completes once the completions of the cancelled scopes that reused the connection
     * of this status have finished
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> awaitCompletionsOfCancelledScopes() {
        return awaitAll(cancelledScopes);
    }

    private static Mono<Void> awaitAll(Queue<Mono<Void>> scopes) {
        return Mono.defer(() -> {
            List<Mono<Void>> pending = List.copyOf(scopes);
            // A scope can start or be cancelled while waiting for the others
            return pending.isEmpty() ? EMPTY : Mono.when(pending).then(awaitAll(scopes));
        });
    }

    /**
     * Runs the completion callbacks and closes the connection. A failing step doesn't prevent the following ones:
     * its failure is collected.
     */
    private Mono<Void> release(Function<ReactiveConnectionSynchronization, Publisher<Void>> completion,
                               Supplier<Publisher<Void>> closeConnection,
                               List<Throwable> failures) {
        // The scopes that reuse the connection can still be using it
        Mono<Void> release = awaitAll(reusingScopes).then(forEachSynchronizations(completion, failures));
        if (isNew) {
            release = release.then(forEachSynchronizations(ReactiveConnectionSynchronization::onClose, failures));
        }
        release = release.then(collectFailure(closeConnection, failures));
        if (isNew) {
            release = release.then(forEachSynchronizations(ReactiveConnectionSynchronization::afterClose, failures));
        }
        return release;
    }

    /**
     * Runs a callback of the synchronizations one after another, in the reverse order.
     */
    private Mono<Void> forEachSynchronizations(Function<ReactiveConnectionSynchronization, Publisher<Void>> callback,
                                               List<Throwable> failures) {
        return Mono.defer(() -> {
            if (connectionSynchronizations == null) {
                return EMPTY;
            }
            // A callback can register another synchronization
            List<ReactiveConnectionSynchronization> synchronizations = new ArrayList<>(connectionSynchronizations);
            Mono<Void> chain = EMPTY;
            ListIterator<ReactiveConnectionSynchronization> listIterator = synchronizations.listIterator(synchronizations.size());
            while (listIterator.hasPrevious()) {
                ReactiveConnectionSynchronization synchronization = listIterator.previous();
                chain = chain.then(collectFailure(() -> callback.apply(synchronization), failures));
            }
            return chain;
        });
    }

    /**
     * Runs a step when it is subscribed, after the previous step has finished. A failure of the step,
     * whether it is thrown when the publisher is created or signalled by the publisher, is collected.
     */
    private static Mono<Void> collectFailure(Supplier<Publisher<Void>> step, List<Throwable> failures) {
        return Mono.defer(() -> Mono.from(step.get())).onErrorResume(failure -> {
            failures.add(failure);
            return EMPTY;
        });
    }

    private static Throwable combine(List<Throwable> failures) {
        if (failures.size() == 1) {
            return failures.get(0);
        }
        IllegalStateException e = new IllegalStateException("Error executing connection synchronizations", failures.get(0));
        for (int i = 1; i < failures.size(); i++) {
            e.addSuppressed(failures.get(i));
        }
        return e;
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
        public Publisher<Void> onError(Throwable throwable) {
            // The same as for a synchronous connection, the completion is always invoked
            return onComplete();
        }

        @Override
        public Publisher<Void> onCancel() {
            return onComplete();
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
