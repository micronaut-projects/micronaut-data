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
import io.micronaut.data.connection.exceptions.ConnectionException;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The default reactive connection status.
 *
 * <p>A scope that reuses the connection of an enclosing scope gets its own status, created with
 * {@link #reuse(ConnectionDefinition, ReactorConnectionOperations, boolean)}. The scopes reusing a connection
 * form a tree, following the Reactor context: a scope started by the work, a synchronization or the completion
 * of another scope descends from it. A scope never waits for the work of another scope: overlapping uses of the
 * connection that would mix statements across transactions are rejected instead, with a {@link ConnectionException}:</p>
 * <ul>
 *     <li>A transaction that begins on a reused connection owns the connection for its subtree, from when its scope
 *     acquires the connection until its completion, commit or rollback and the completion of its descendants
 *     included, has finished, even when its cancellation arrives late. A scope that doesn't run within the
 *     transaction, with or without a transaction, fails while the work of the transaction is running.</li>
 *     <li>A transaction fails when it begins while the work of a scope without a transaction that it doesn't run
 *     within is running, so that the statements of that scope can't end up in the transaction.</li>
 *     <li>Scopes without a transaction run concurrently with one another, as do the scopes within one
 *     transaction.</li>
 *     <li>The work of a scope ends when it is cancelled, or when it completes or fails: the commit or rollback of
 *     a transaction that completes or fails is part of its work, while the commit or rollback of a cancelled
 *     transaction is part of its completion. A scope that would be rejected by a scope whose work has already ended
 *     waits for the completion of that scope to finish instead, then acquires the connection following the same
 *     rules, unless one of the scopes it runs in is completing: such a scope is rejected. Only a completing scope
 *     waits for the scopes that run in it, so a waiting scope is never waited for, and waits never form a cycle.
 *     A transaction that follows a cancelled one, for example after taking the first result of the cancelled one,
 *     waits for its commit or rollback; it fails when the cancellation hasn't arrived yet.</li>
 * </ul>
 * <p>The status that opened the connection, and every scope, ends once the scopes that reuse its connection have
 * finished.</p>
 *
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 4.2.0
 */
@Internal
public final class DefaultReactiveConnectionStatus<C> implements ReactiveConnectionStatus<C> {

    /**
     * The key of the Reactor context entry that tells the connection operations that the scope acquiring
     * a connection begins a transaction. The entry only applies to the acquisition: it is removed from the context
     * of the work and of the completion of the scope.
     *
     * @since 5.3.0
     */
    @Internal
    public static final String TRANSACTION_SCOPE = "io.micronaut.data.connection.reactive.TRANSACTION_SCOPE";

    /**
     * The key of the Reactor context of a completion registered with {@link #addCompletingScope(Publisher)}: the scopes
     * it starts on the connection don't wait for it.
     *
     * @since 5.3.0
     */
    @Internal
    public static final String COMPLETING_SCOPE = "io.micronaut.data.connection.reactive.COMPLETING_SCOPE";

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
    // The completions of the scopes on this connection that ended before their completion finished, such as a cancelled
    // transaction: the next scope that reuses the connection, and the close of the connection, wait for them
    private final Queue<Mono<Void>> completingScopes = new ConcurrentLinkedQueue<>();

    // The scopes that reuse the connection, from when they acquire it until their completion has finished
    private final Queue<Mono<Void>> reusingScopes = new ConcurrentLinkedQueue<>();
    // For the status that opened the connection: the scopes that acquired it, until their completion has finished.
    // Guarded by itself, as is whether the work of each of them is running.
    private final List<DefaultReactiveConnectionStatus<C>> acquisitions = new ArrayList<>(2);

    // For a scope that reuses the connection: the status it reuses the connection of, whether it owns the connection
    // for its subtree, whether its work is running, and the end of the scope
    @Nullable
    private DefaultReactiveConnectionStatus<C> reusedFrom;
    private boolean owner;
    private boolean working;
    private boolean completing;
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
        this(connection, definition, connectionOperations, isNew, executor, executor == null ? null : Schedulers.fromExecutor(executor));
    }

    private DefaultReactiveConnectionStatus(C connection,
                                            ConnectionDefinition definition,
                                            ReactorConnectionOperations<C> connectionOperations,
                                            boolean isNew,
                                            @Nullable Executor executor,
                                            @Nullable Scheduler scheduler) {
        this.connection = connection;
        this.definition = definition;
        this.connectionOperations = connectionOperations;
        this.isNew = isNew;
        this.executor = executor;
        this.scheduler = scheduler;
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
        // Unlike the Flux variant, there is no fast path for a subscription on the connection's thread: the request
        // of a Mono subscriber can come later from another thread, and a source such as Mono.fromSupplier runs the
        // work when it is requested, so the request must also be moved to the connection's thread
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
        Scheduler connectionScheduler = scheduler;
        if (connectionScheduler == null) {
            return Flux.defer(work);
        }
        // Only the subscription needs the connection's thread, not the subscriber's requests: when it is already on
        // the connection's thread, the work doesn't need to be scheduled
        return Flux.defer(() -> isOnConnectionThread() ? work.get() : Flux.<T>defer(work).subscribeOn(connectionScheduler, false));
    }

    private boolean isOnConnectionThread() {
        return executor instanceof ThreadBoundExecutor threadBoundExecutor && threadBoundExecutor.isCurrentThread();
    }

    /**
     * Registers the completion of a scope on this connection that ended before its completion finished, such as
     * a transaction cancelled by its subscriber, whose commit still runs. The scopes that reuse the connection next
     * start, and the connection is closed, once the completion has finished. A failure of the completion is ignored
     * here: it is the scope's to report. A completion that is already running should have {@link #COMPLETING_SCOPE} in
     * its context, so that the scopes it starts on the connection don't wait for it. The completion is registered
     * with the status that opened the connection, also when this status is the one of a scope that reuses it.
     *
     * @param completion The completion
     * @since 5.3.0
     */
    @Internal
    public void addCompletingScope(Publisher<Void> completion) {
        Queue<Mono<Void>> rootCompletingScopes = root().completingScopes;
        AtomicReference<Mono<Void>> self = new AtomicReference<>();
        Mono<Void> completed = Mono.from(completion)
            .onErrorResume(e -> Mono.empty())
            .contextWrite(context -> context.put(COMPLETING_SCOPE, Boolean.TRUE))
            // Removed before the waiters are signalled, so that they don't wait for it again
            .doOnTerminate(() -> rootCompletingScopes.remove(self.get()))
            .cache();
        self.set(completed);
        rootCompletingScopes.add(completed);
        completed.subscribe();
    }

    /**
     * @return A publisher that completes once the completions registered with {@link #addCompletingScope(Publisher)} on
     * the connection have finished
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> awaitCompletingScopes() {
        return root().awaitOwnCompletingScopes();
    }

    /**
     * Only the status that opened the connection holds completions: the release of a scope that reuses the connection,
     * which can be started by such a completion, doesn't wait for them.
     */
    private Mono<Void> awaitOwnCompletingScopes() {
        return Mono.defer(() -> {
            List<Mono<Void>> pending = List.copyOf(completingScopes);
            // A completion may register another one
            return pending.isEmpty() ? EMPTY : Mono.when(pending).then(awaitOwnCompletingScopes());
        });
    }

    int completingScopeCount() {
        return root().completingScopes.size();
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
        if (connectionSynchronizations.size() > 1) {
            OrderUtil.sort(connectionSynchronizations);
        }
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
     * arrives: this status waits for it before it releases or closes the connection. The work of the scope starts
     * once {@link #acquire()} has completed.
     *
     * @param definition           The definition of the scope
     * @param connectionOperations The connection operations
     * @param transaction          Whether the scope begins a transaction, which owns the connection for its subtree
     * @return The status of the scope
     * @since 5.3.0
     */
    @Internal
    public DefaultReactiveConnectionStatus<C> reuse(ConnectionDefinition definition,
                                                    ReactorConnectionOperations<C> connectionOperations,
                                                    boolean transaction) {
        DefaultReactiveConnectionStatus<C> scope = new DefaultReactiveConnectionStatus<>(connection, definition, connectionOperations, false, executor, scheduler);
        scope.reusedFrom = this;
        scope.owner = transaction;
        reusingScopes.add(scope.scopeDone);
        return scope;
    }

    /**
     * Acquires the connection for the work of a scope created with
     * {@link #reuse(ConnectionDefinition, ReactorConnectionOperations, boolean)}, following the rules of the class
     * documentation: fails with a {@link ConnectionException} when the use of the connection by the scope overlaps
     * with the work of a scope it would mix its statements with.
     *
     * @return A publisher that completes once the work of the scope can start
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> acquire() {
        return Mono.defer(() -> {
            List<DefaultReactiveConnectionStatus<C>> rootAcquisitions = root().acquisitions;
            List<DefaultReactiveConnectionStatus<C>> finishingAcquisitions = new ArrayList<>(1);
            synchronized (rootAcquisitions) {
                for (DefaultReactiveConnectionStatus<C> acquired : rootAcquisitions) {
                    if (overlapsWith(acquired)) {
                        if (acquired.working) {
                            return Mono.error(overlapFailure(acquired));
                        }
                        finishingAcquisitions.add(acquired);
                    }
                }
                if (finishingAcquisitions.isEmpty()) {
                    working = true;
                    rootAcquisitions.add(this);
                    return EMPTY;
                }
                if (runsInACompletingScope()) {
                    // The completing scope this scope runs in waits for it: waiting could close a cycle
                    return Mono.error(overlapFailure(finishingAcquisitions.get(0)));
                }
            }
            // Neither a completion nor what it waits for depends on this scope
            return Mono.when(finishingAcquisitions.stream().map(acquired -> acquired.scopeDone).toList()).then(acquire());
        });
    }

    private boolean runsInACompletingScope() {
        for (DefaultReactiveConnectionStatus<C> current = reusedFrom; current != null; current = current.reusedFrom) {
            if (current.completing) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return Whether this new scope would mix its statements with those of the scope that acquired the connection
     */
    private boolean overlapsWith(DefaultReactiveConnectionStatus<C> acquired) {
        return (owner || acquired.owner) && !isWithin(acquired);
    }

    private ConnectionException overlapFailure(DefaultReactiveConnectionStatus<C> acquired) {
        String name = acquired.definition.getName();
        String user = name == null ? "" : " [" + name + "]";
        String message;
        if (acquired.owner) {
            message = "Cannot use a connection while a transaction" + user + " that the operation doesn't run in uses it";
        } else {
            message = "Cannot begin a transaction on a connection while an operation" + user + " that the transaction doesn't run in uses it";
        }
        return new ConnectionException(message + ": use a separate connection, for example with the REQUIRES_NEW propagation, "
            + "or don't overlap a transaction with other work on a connection opened by an enclosing scope");
    }

    /**
     * @return Whether this status is the scope or descends from it
     */
    private boolean isWithin(DefaultReactiveConnectionStatus<C> scope) {
        for (DefaultReactiveConnectionStatus<C> current = this; current != null; current = current.reusedFrom) {
            if (current == scope) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The status of the scope that opened the connection: this status, or the one whose connection the scope
     * of this status reuses, directly or through other scopes
     * @since 5.3.0
     */
    @Internal
    public DefaultReactiveConnectionStatus<C> getOpeningStatus() {
        return root();
    }

    private DefaultReactiveConnectionStatus<C> root() {
        DefaultReactiveConnectionStatus<C> root = this;
        while (root.reusedFrom != null) {
            root = root.reusedFrom;
        }
        return root;
    }

    /**
     * Runs the completion of a scope created with {@link #reuse(ConnectionDefinition, ReactorConnectionOperations, boolean)}
     * after its work completed, failed or was cancelled, and ends the scope once it has finished, together with the
     * scopes that the completion started on the connection, for example a synchronization that runs a statement.
     * The scope ends before the completion signals its end, so the work that follows the scope finds it ended.
     *
     * @param completion The completion of the scope
     * @return The completion
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> completeReusingScope(Publisher<Void> completion) {
        Mono<Void> awaitScopesOfTheCompletion = awaitAll(reusingScopes);
        return Mono.defer(() -> {
                stopWorking();
                return Mono.from(completion);
            })
            .onErrorResume(failure -> awaitScopesOfTheCompletion.then(Mono.error(failure)))
            .then(awaitScopesOfTheCompletion)
            // Ends the scope before the signal reaches the subscriber, which can use the connection next
            .doOnTerminate(this::endReusingScope)
            .doOnCancel(this::endReusingScope);
    }

    private void endReusingScope() {
        if (reusedFrom != null) {
            reusedFrom.reusingScopes.remove(scopeDone);
            List<DefaultReactiveConnectionStatus<C>> rootAcquisitions = root().acquisitions;
            synchronized (rootAcquisitions) {
                rootAcquisitions.remove(this);
            }
        }
        scopeFinished.tryEmitEmpty();
    }

    private void stopWorking() {
        List<DefaultReactiveConnectionStatus<C>> rootAcquisitions = root().acquisitions;
        synchronized (rootAcquisitions) {
            working = false;
            completing = true;
        }
    }

    private static Mono<Void> awaitAll(Queue<Mono<Void>> scopes) {
        return Mono.defer(() -> {
            List<Mono<Void>> pending = List.copyOf(scopes);
            // A scope can start while waiting for the others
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
        // The completions registered with addCompletingScope, such as the commit of a cancelled transaction, and the
        // scopes that reuse the connection can still be using it
        Mono<Void> release = awaitOwnCompletingScopes().then(awaitAll(reusingScopes)).then(forEachSynchronizations(completion, failures));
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
