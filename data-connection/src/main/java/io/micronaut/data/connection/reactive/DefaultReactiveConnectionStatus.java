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
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The default reactive connection status.
 *
 * <p>A scope that reuses the connection of an enclosing scope gets its own status, created with
 * {@link #reuse(ConnectionDefinition, ReactorConnectionOperations, boolean)}. The scopes reusing a connection
 * form a tree, following the Reactor context: a scope started by the work, a synchronization or the completion
 * of another scope descends from it. The scopes share the connection by one ownership rule:</p>
 * <ul>
 *     <li>A transaction that begins on a reused connection owns the connection for its subtree, from when its scope
 *     acquires the connection until its completion, commit or rollback and the completion of its descendants
 *     included, has finished, even when its cancellation arrives late.</li>
 *     <li>A scope that acquires the connection outside the subtree of an owning transaction, with or without a
 *     transaction, waits until the owning transactions that acquired the connection before it have finished,
 *     in order.</li>
 *     <li>Scopes without a transaction don't wait for one another: they run concurrently when no transaction
 *     owns the connection. A transaction doesn't wait for scopes without a transaction that are already running:
 *     such a scope can depend on the transaction (for example both are combined with {@code zip}), or start
 *     a transaction of its own, so waiting for it could never end. Their statements can run in the transaction.</li>
 *     <li>A scope never waits for a scope it runs in (its ancestors), for a scope outside the subtree of the nearest
 *     owning transaction it runs in (such a scope waits for that transaction), or for a scope that waits, directly
 *     or not, for one of its ancestors: each of these would wait for the scope in return.</li>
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
    // For the status that opened the connection: the transactions that own it for their subtree, in the order they
    // acquired it, until their completion has finished. Guarded by itself, as are the scopes each of them waits for.
    private final List<DefaultReactiveConnectionStatus<C>> owners = new ArrayList<>(1);

    // For a scope that reuses the connection: the status it reuses the connection of, whether it owns the connection
    // for its subtree, what it waits for before its work starts, and the end of the scope
    @Nullable
    private DefaultReactiveConnectionStatus<C> reusedFrom;
    private boolean owner;
    private Mono<Void> ownersAhead = EMPTY;
    private List<DefaultReactiveConnectionStatus<C>> waitingFor = List.of();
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
     * arrives: this status waits for it before it releases or closes the connection. The scope takes its place among
     * the owners of the connection, see the class documentation: {@link #awaitOwnersAhead()} completes when its work
     * can start.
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
        DefaultReactiveConnectionStatus<C> scope = new DefaultReactiveConnectionStatus<>(connection, definition, connectionOperations, false, executor);
        scope.reusedFrom = this;
        scope.owner = transaction;
        reusingScopes.add(scope.scopeDone);
        List<DefaultReactiveConnectionStatus<C>> rootOwners = root().owners;
        synchronized (rootOwners) {
            DefaultReactiveConnectionStatus<C> enclosingOwner = scope.nearestOwnerAncestor();
            List<DefaultReactiveConnectionStatus<C>> ahead = new ArrayList<>(1);
            for (DefaultReactiveConnectionStatus<C> existingOwner : rootOwners) {
                if (scope.mustWaitFor(existingOwner, enclosingOwner)) {
                    ahead.add(existingOwner);
                }
            }
            if (transaction) {
                rootOwners.add(scope);
            }
            if (!ahead.isEmpty()) {
                scope.waitingFor = ahead;
                scope.ownersAhead = Mono.when(ahead.stream().map(acquired -> acquired.scopeDone).toList())
                    .doFinally(signal -> scope.stopWaiting());
            }
        }
        return scope;
    }

    /**
     * @return A publisher that completes once the work of a scope created with
     * {@link #reuse(ConnectionDefinition, ReactorConnectionOperations, boolean)} can start: the scopes
     * it has to wait for have finished
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> awaitOwnersAhead() {
        return ownersAhead;
    }

    private void stopWaiting() {
        List<DefaultReactiveConnectionStatus<C>> rootOwners = root().owners;
        synchronized (rootOwners) {
            waitingFor = List.of();
        }
    }

    /**
     * Whether this new scope waits for a transaction that acquired the connection before it.
     * See the class documentation.
     */
    private boolean mustWaitFor(DefaultReactiveConnectionStatus<C> existingOwner, @Nullable DefaultReactiveConnectionStatus<C> enclosingOwner) {
        if (isWithin(existingOwner)) {
            // A transaction this scope runs in
            return false;
        }
        if (enclosingOwner != null && !existingOwner.isWithin(enclosingOwner)) {
            // Waits for the transaction this scope runs in
            return false;
        }
        return !existingOwner.waitsForAncestorOf(this);
    }

    /**
     * @return Whether this scope waits, directly or through the scopes it waits for, for a scope that
     * the given scope runs in
     */
    private boolean waitsForAncestorOf(DefaultReactiveConnectionStatus<C> scope) {
        List<DefaultReactiveConnectionStatus<C>> pending = new ArrayList<>(waitingFor);
        Set<DefaultReactiveConnectionStatus<C>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        while (!pending.isEmpty()) {
            DefaultReactiveConnectionStatus<C> awaited = pending.remove(pending.size() - 1);
            if (scope.isWithin(awaited)) {
                return true;
            }
            if (visited.add(awaited)) {
                pending.addAll(awaited.waitingFor);
            }
        }
        return false;
    }

    @Nullable
    private DefaultReactiveConnectionStatus<C> nearestOwnerAncestor() {
        for (DefaultReactiveConnectionStatus<C> current = reusedFrom; current != null; current = current.reusedFrom) {
            if (current.owner) {
                return current;
            }
        }
        return null;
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
     *
     * @param completion The completion of the scope
     * @return The completion
     * @since 5.3.0
     */
    @Internal
    public Mono<Void> completeReusingScope(Publisher<Void> completion) {
        Mono<Void> awaitScopesOfTheCompletion = awaitAll(reusingScopes);
        return Mono.defer(() -> Mono.from(completion))
            .onErrorResume(failure -> awaitScopesOfTheCompletion.then(Mono.error(failure)))
            .then(awaitScopesOfTheCompletion)
            .doFinally(signal -> endReusingScope());
    }

    private void endReusingScope() {
        if (reusedFrom != null) {
            reusedFrom.reusingScopes.remove(scopeDone);
            List<DefaultReactiveConnectionStatus<C>> rootOwners = root().owners;
            synchronized (rootOwners) {
                rootOwners.remove(this);
                waitingFor = List.of();
            }
        }
        scopeFinished.tryEmitEmpty();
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
