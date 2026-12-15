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
package io.micronaut.data.connection.support;

import io.micronaut.core.annotation.Internal;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.async.propagation.ReactorPropagation;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.exceptions.NoConnectionException;
import io.micronaut.data.connection.reactive.DefaultReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactorConnectionOperations;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The reactive MongoDB connection operations implementation.
 *
 * @param <C> The connection type
 * @author Denis Stepanov
 * @since 4.0.0
 */
@Internal
public abstract class AbstractReactorConnectionOperations<C> implements ReactorConnectionOperations<C> {

    // A scope that reuses a connection doesn't close it
    private static final Supplier<Publisher<Void>> NO_CLOSE = Mono::empty;

    /**
     * Open a new connection.
     *
     * @param definition The connection definition
     * @return new connection publisher
     */
    @NonNull
    protected abstract Publisher<C> openConnection(@NonNull ConnectionDefinition definition);

    /**
     * Close the connection.
     *
     * @param connection The connection
     * @param definition The connection definition
     * @return closed publisher
     */
    @NonNull
    protected abstract Publisher<Void> closeConnection(@NonNull C connection, @NonNull ConnectionDefinition definition);

    /**
     * Returns the executor a connection that was just opened must be used on, for a connection bound to a thread.
     * It is invoked when the connection is emitted by {@link #openConnection(ConnectionDefinition)}, so an implementation
     * can capture the opening thread. Operations on the connection, including closing it, run on the executor.
     *
     * @param connection The connection
     * @param definition The connection definition
     * @return The executor, or {@code null} if the connection can be used from any thread
     * @since 5.3.0
     */
    @Nullable
    protected Executor connectionExecutor(@NonNull C connection, @NonNull ConnectionDefinition definition) {
        return null;
    }

    @Override
    public boolean managesConnection(ConnectionStatus<C> connectionStatus) {
        if (connectionStatus instanceof DefaultReactiveConnectionStatus<C> reactiveConnectionStatus) {
            return reactiveConnectionStatus.isConnectionOf(this);
        }
        return false;
    }

    @Override
    public final Optional<ConnectionStatus<C>> findConnectionStatus(@NonNull ContextView contextView) {
        return ReactorPropagation.findAllContextElements(contextView, ConnectionStatus.class)
            .filter(e -> managesConnection(e))
            .map(status -> (ConnectionStatus<C>) status)
            .findFirst();
    }

    @NonNull
    @Override
    public <T> Flux<T> withConnectionFlux(@NonNull ConnectionDefinition definition,
                                          @NonNull Function<ConnectionStatus<C>, Flux<T>> callback) {
        Objects.requireNonNull(callback, "Callback cannot be null");
        return Flux.deferContextual(contextView -> {
            ConnectionStatus<C> existing = findConnectionStatus(contextView).orElse(null);
            boolean transaction = isTransactionScope(contextView);
            Flux<T> scope;
            if (existing != null) {
                scope = switch (definition.getPropagationBehavior()) {
                    case REQUIRED, MANDATORY ->
                        existingConnectionFlux(definition, callback, existing, transaction, contextView);
                    case REQUIRES_NEW -> openConnectionFlux(definition, callback);
                };
            } else {
                scope = switch (definition.getPropagationBehavior()) {
                    case REQUIRED, REQUIRES_NEW -> openConnectionFlux(definition, callback);
                    case MANDATORY -> throw noConnectionFound();
                };
            }
            // The scopes started by the work or the completion of this scope don't begin the transaction
            return scope.contextWrite(AbstractReactorConnectionOperations::withoutTransactionScope);
        });
    }

    /**
     * The synchronizations registered for a scope that reuses a connection run when the scope completes,
     * as for a scope that opened the connection; the connection is closed by the scope that opened it.
     * The status of the scope is the one found in the context of its work and of its completion. The scope
     * acquires the connection following the rules of {@link DefaultReactiveConnectionStatus}: its work fails when
     * it overlaps with a scope it would mix its statements with. The acquisition is part of the work, so that
     * a scope that fails or is cancelled while it acquires the connection is completed. Before that, the scope waits for
     * the completions registered with {@link DefaultReactiveConnectionStatus#addCompletingScope(Publisher)}, such as the
     * commit of a cancelled transaction, unless such a completion started it.
     */
    private <T> Flux<T> existingConnectionFlux(ConnectionDefinition definition,
                                               Function<ConnectionStatus<C>, Flux<T>> callback,
                                               ConnectionStatus<C> existing,
                                               boolean transaction,
                                               ContextView contextView) {
        return awaitCompletingScopes(existing, contextView).thenMany(Flux.usingWhen(
            Mono.fromSupplier(() -> reusedConnectionStatus(definition, existing, transaction)),
            connectionStatus -> connectionStatus.acquire()
                .thenMany(Flux.defer(() -> applyCallbackFlux(callback, connectionStatus)))
                .contextWrite(ctx -> addClientSession(ctx, connectionStatus)),
            connectionStatus -> reusingScopeCompletion(connectionStatus, connectionStatus.onComplete(NO_CLOSE)),
            (connectionStatus, throwable) -> reusingScopeCompletion(connectionStatus, connectionStatus.onError(throwable, NO_CLOSE)),
            connectionStatus -> reusingScopeCompletion(connectionStatus, connectionStatus.onCancel(NO_CLOSE))
        ));
    }

    private static Mono<Void> awaitCompletingScopes(ConnectionStatus<?> existing, ContextView contextView) {
        // A scope started by such a completion doesn't wait for it
        return existing instanceof DefaultReactiveConnectionStatus<?> status && !contextView.hasKey(DefaultReactiveConnectionStatus.COMPLETING_SCOPE)
            ? status.awaitCompletingScopes()
            : Mono.empty();
    }

    private <T> Flux<T> openConnectionFlux(ConnectionDefinition definition, Function<ConnectionStatus<C>, Flux<T>> callback) {
        return Flux.usingWhen(
            Mono.from(openConnection(definition)).map(connection -> newConnectionStatus(connection, definition)),
            connectionStatus -> applyCallbackFlux(callback, connectionStatus).contextWrite(ctx -> addClientSession(ctx, connectionStatus)),
            connectionStatus -> connectionStatus.onComplete(closer(connectionStatus)),
            (connectionStatus, throwable) -> connectionStatus.onError(throwable, closer(connectionStatus)),
            connectionStatus -> connectionStatus.onCancel(closer(connectionStatus))
        );
    }

    @NonNull
    @Override
    public <T> Mono<T> withConnectionMono(@NonNull ConnectionDefinition definition,
                                          @NonNull Function<ConnectionStatus<C>, Mono<T>> callback) {
        Objects.requireNonNull(callback, "Callback cannot be null");
        return Mono.deferContextual(contextView -> {
            ConnectionStatus<C> existing = findConnectionStatus(contextView).orElse(null);
            boolean transaction = isTransactionScope(contextView);
            Mono<T> scope;
            if (existing != null) {
                scope = switch (definition.getPropagationBehavior()) {
                    case REQUIRED, MANDATORY ->
                        existingConnectionMono(definition, callback, existing, transaction, contextView);
                    case REQUIRES_NEW -> openConnectionMono(definition, callback);
                };
            } else {
                scope = switch (definition.getPropagationBehavior()) {
                    case REQUIRED, REQUIRES_NEW -> openConnectionMono(definition, callback);
                    case MANDATORY -> throw noConnectionFound();
                };
            }
            // The scopes started by the work or the completion of this scope don't begin the transaction
            return scope.contextWrite(AbstractReactorConnectionOperations::withoutTransactionScope);
        });
    }

    /**
     * See {@link #existingConnectionFlux(ConnectionDefinition, Function, ConnectionStatus, boolean, ContextView)}.
     */
    private <T> Mono<T> existingConnectionMono(ConnectionDefinition definition,
                                               Function<ConnectionStatus<C>, Mono<T>> callback,
                                               ConnectionStatus<C> existing,
                                               boolean transaction,
                                               ContextView contextView) {
        return awaitCompletingScopes(existing, contextView).then(Mono.usingWhen(
            Mono.fromSupplier(() -> reusedConnectionStatus(definition, existing, transaction)),
            connectionStatus -> connectionStatus.acquire()
                .then(Mono.defer(() -> applyCallbackMono(callback, connectionStatus)))
                .contextWrite(ctx -> addClientSession(ctx, connectionStatus)),
            connectionStatus -> reusingScopeCompletion(connectionStatus, connectionStatus.onComplete(NO_CLOSE)),
            (connectionStatus, throwable) -> reusingScopeCompletion(connectionStatus, connectionStatus.onError(throwable, NO_CLOSE)),
            connectionStatus -> reusingScopeCompletion(connectionStatus, connectionStatus.onCancel(NO_CLOSE))
        ));
    }

    private DefaultReactiveConnectionStatus<C> reusedConnectionStatus(ConnectionDefinition definition, ConnectionStatus<C> existing, boolean transaction) {
        if (existing instanceof DefaultReactiveConnectionStatus<C> existingStatus) {
            return existingStatus.reuse(definition, this, transaction);
        }
        return new DefaultReactiveConnectionStatus<>(existing.getConnection(), definition, this, false, null);
    }

    private static boolean isTransactionScope(ContextView contextView) {
        return Boolean.TRUE.equals(contextView.getOrDefault(DefaultReactiveConnectionStatus.TRANSACTION_SCOPE, Boolean.FALSE));
    }

    private static Context withoutTransactionScope(Context context) {
        return context.delete(DefaultReactiveConnectionStatus.TRANSACTION_SCOPE);
    }

    /**
     * The completion of a scope that reuses a connection ends the scope for the scope it reuses the connection of.
     * It runs with the status of the scope in its context: a scope started by a synchronization descends from
     * this scope, and this scope ends once it has finished.
     */
    private Publisher<Void> reusingScopeCompletion(DefaultReactiveConnectionStatus<C> connectionStatus,
                                                   Publisher<Void> completion) {
        return connectionStatus.completeReusingScope(completion).contextWrite(ctx -> addClientSession(ctx, connectionStatus));
    }

    private <T> Mono<T> openConnectionMono(ConnectionDefinition definition, Function<ConnectionStatus<C>, Mono<T>> callback) {
        return Mono.usingWhen(
            Mono.from(openConnection(definition)).map(connection -> newConnectionStatus(connection, definition)),
            connectionStatus -> applyCallbackMono(callback, connectionStatus).contextWrite(ctx -> addClientSession(ctx, connectionStatus)),
            connectionStatus -> connectionStatus.onComplete(closer(connectionStatus)),
            (connectionStatus, throwable) -> connectionStatus.onError(throwable, closer(connectionStatus)),
            connectionStatus -> connectionStatus.onCancel(closer(connectionStatus))
        );
    }

    private DefaultReactiveConnectionStatus<C> newConnectionStatus(C connection, ConnectionDefinition definition) {
        return new DefaultReactiveConnectionStatus<>(connection, definition, this, true, connectionExecutor(connection, definition));
    }

    private Supplier<Publisher<Void>> closer(DefaultReactiveConnectionStatus<C> connectionStatus) {
        C connection = connectionStatus.getConnection();
        ConnectionDefinition definition = connectionStatus.getDefinition();
        if (connectionStatus.getScheduler() == null) {
            // The connection can be closed from any thread, the supplier is invoked when the close is subscribed
            return () -> closeConnection(connection, definition);
        }
        return () -> connectionStatus.onConnectionExecutor(() -> Mono.from(closeConnection(connection, definition)));
    }

    private NoConnectionException noConnectionFound() {
        return new NoConnectionException("No existing connection found for connection marked with propagation 'mandatory'");
    }

    @NonNull
    private Context addClientSession(@NonNull Context context, @NonNull ConnectionStatus<C> status) {
        return ReactorPropagation.addContextElement(
            context,
            status
        );
    }

    private <T> Flux<T> applyCallbackFlux(Function<ConnectionStatus<C>, Flux<T>> callback, DefaultReactiveConnectionStatus<C> connectionStatus) {
        try {
            return callback.apply(connectionStatus);
        } catch (Exception e) {
            return Flux.error(e);
        }
    }

    private <T> Mono<T> applyCallbackMono(Function<ConnectionStatus<C>, Mono<T>> callback, DefaultReactiveConnectionStatus<C> connectionStatus) {
        try {
            return callback.apply(connectionStatus);
        } catch (Exception e) {
            return Mono.error(e);
        }
    }

}
