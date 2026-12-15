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
package io.micronaut.data.connection.reactive;

import io.micronaut.core.order.Ordered;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionSynchronization;
import io.micronaut.data.connection.support.DefaultConnectionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscription;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class DefaultReactiveConnectionStatusTest {

    private static final int[] ORDERS = {10, 1, 5};

    @Test
    void reactiveSynchronizationsRunInTheOrderOfASynchronousStatus() {
        var reactiveEvents = new ArrayList<String>();
        var reactiveStatus = newReactiveStatus();
        var syncEvents = new ArrayList<String>();
        var syncStatus = newSyncStatus();
        for (int order : ORDERS) {
            reactiveStatus.registerReactiveSynchronization(new OrderedReactiveSynchronization(order, reactiveEvents));
            syncStatus.registerSynchronization(new OrderedSynchronization(order, syncEvents));
        }

        Mono.from(reactiveStatus.onComplete(Mono::empty)).block();
        syncStatus.complete();

        assertIterableEquals(List.of("10", "5", "1"), syncEvents);
        assertIterableEquals(syncEvents, reactiveEvents);
    }

    @Test
    void synchronousSynchronizationsKeepTheirOrderOnAReactiveStatus() {
        var reactiveEvents = new ArrayList<String>();
        var reactiveStatus = newReactiveStatus();
        var syncEvents = new ArrayList<String>();
        var syncStatus = newSyncStatus();
        for (int order : ORDERS) {
            reactiveStatus.registerSynchronization(new OrderedSynchronization(order, reactiveEvents));
            syncStatus.registerSynchronization(new OrderedSynchronization(order, syncEvents));
        }

        Mono.from(reactiveStatus.onComplete(Mono::empty)).block();
        syncStatus.complete();

        assertIterableEquals(List.of("10", "5", "1"), syncEvents);
        assertIterableEquals(syncEvents, reactiveEvents);
    }

    @Test
    void theConnectionIsClosedAfterTheCompletingScopes() {
        var events = new CopyOnWriteArrayList<String>();
        var status = newReactiveStatus();
        status.addCompletingScope(Mono.delay(Duration.ofMillis(200)).then(Mono.fromRunnable(() -> events.add("completed"))));
        status.addCompletingScope(Mono.delay(Duration.ofMillis(100)).then(Mono.error(new IllegalStateException("ignored"))));

        Mono.from(status.onCancel(() -> Mono.fromRunnable(() -> events.add("closed")))).block();

        assertIterableEquals(List.of("completed", "closed"), events);
        assertEquals(0, status.completingScopeCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"complete", "error", "cancel"})
    void theSynchronizationsAreInvokedAfterTheCompletingScopes(String end) {
        var state = new AtomicReference<>("changed");
        var observed = new CopyOnWriteArrayList<String>();
        var status = newReactiveStatus();
        status.registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            public Publisher<Void> onComplete() {
                // Observed when the callback is invoked, not when its publisher is subscribed
                observed.add(state.get());
                return Mono.empty();
            }

            @Override
            public Publisher<Void> onError(Throwable throwable) {
                observed.add(state.get());
                return Mono.empty();
            }

            @Override
            public Publisher<Void> onCancel() {
                observed.add(state.get());
                return Mono.empty();
            }
        });
        status.addCompletingScope(Mono.delay(Duration.ofMillis(100)).then(Mono.fromRunnable(() -> state.set("restored"))));

        Publisher<Void> completion = switch (end) {
            case "complete" -> status.onComplete(Mono::empty);
            case "error" -> status.onError(new IllegalStateException("failed"), Mono::empty);
            default -> status.onCancel(Mono::empty);
        };
        Mono.from(completion).onErrorResume(e -> Mono.empty()).block(Duration.ofSeconds(5));

        assertIterableEquals(List.of("restored"), observed);
    }

    @Test
    void completionsRegisteredWhileTheConnectionIsClosedAreNotWaitedForAgain() throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 200; i++) {
                var status = newReactiveStatus();
                var start = new CountDownLatch(1);
                Future<?> registrations = executor.submit(() -> {
                    start.await();
                    for (int j = 0; j < 20; j++) {
                        status.addCompletingScope(Mono.<Void>empty().subscribeOn(Schedulers.parallel()));
                    }
                    return null;
                });
                Future<?> close = executor.submit(() -> {
                    start.await();
                    for (int j = 0; j < 20; j++) {
                        Mono.from(status.onComplete(Mono::empty)).block(Duration.ofSeconds(5));
                    }
                    return null;
                });
                start.countDown();
                registrations.get(10, TimeUnit.SECONDS);
                close.get(10, TimeUnit.SECONDS);
                status.awaitCompletingScopes().block(Duration.ofSeconds(5));
                assertEquals(0, status.completingScopeCount());
            }
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError(e);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void aScopeReusingTheConnectionSharesTheScheduler() {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var status = new DefaultReactiveConnectionStatus<>("connection", ConnectionDefinition.DEFAULT, null, true, executor);
            var scope = status.reuse(ConnectionDefinition.DEFAULT, null, false);
            var nestedScope = scope.reuse(ConnectionDefinition.DEFAULT, null, true);

            assertSame(status.getScheduler(), scope.getScheduler());
            assertSame(status.getScheduler(), nestedScope.getScheduler());
            assertSame(executor, nestedScope.getExecutor());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void fluxWorkOnTheConnectionThreadIsNotScheduledAgain() throws Exception {
        var executor = new CountingThreadBoundExecutor();
        try {
            var status = new DefaultReactiveConnectionStatus<>("connection", ConnectionDefinition.DEFAULT, null, true, executor);

            // From another thread: scheduled on the connection's thread
            assertIterableEquals(List.of(executor.thread), status.onConnectionExecutorFlux(() -> Flux.defer(() -> Flux.just(Thread.currentThread()))).collectList().block(Duration.ofSeconds(5)));
            assertEquals(1, executor.executions.get());

            // From the connection's thread: runs directly
            Future<Thread> onThread = executor.delegate.submit(() ->
                status.onConnectionExecutorFlux(() -> Flux.defer(() -> Flux.just(Thread.currentThread()))).blockLast()
            );
            assertSame(executor.thread, onThread.get(5, TimeUnit.SECONDS));
            assertEquals(1, executor.executions.get());
        } finally {
            executor.delegate.shutdownNow();
        }
    }

    @Test
    void monoWorkRequestedFromAnotherThreadRunsOnTheConnectionThread() throws Exception {
        var executor = new CountingThreadBoundExecutor();
        try {
            var status = new DefaultReactiveConnectionStatus<>("connection", ConnectionDefinition.DEFAULT, null, true, executor);
            var result = new CompletableFuture<Thread>();
            var subscription = new AtomicReference<Subscription>();

            // Subscribed on the connection's thread without demand
            executor.delegate.submit(() -> status.onConnectionExecutor(() -> Mono.fromSupplier(Thread::currentThread))
                .subscribe(new BaseSubscriber<Thread>() {
                    @Override
                    protected void hookOnSubscribe(Subscription s) {
                        subscription.set(s);
                    }

                    @Override
                    protected void hookOnNext(Thread value) {
                        result.complete(value);
                    }

                    @Override
                    protected void hookOnError(Throwable throwable) {
                        result.completeExceptionally(throwable);
                    }
                })).get(5, TimeUnit.SECONDS);

            // Requested from another thread
            subscription.get().request(1);

            assertSame(executor.thread, result.get(5, TimeUnit.SECONDS));
        } finally {
            executor.delegate.shutdownNow();
        }
    }

    /**
     * A single thread executor that counts the tasks submitted with {@link #execute(Runnable)}.
     */
    private static final class CountingThreadBoundExecutor implements ThreadBoundExecutor {

        private final AtomicInteger executions = new AtomicInteger();
        private volatile Thread thread;
        private final ExecutorService delegate = Executors.newSingleThreadExecutor(runnable -> {
            thread = new Thread(runnable, "connection-thread");
            return thread;
        });

        CountingThreadBoundExecutor() throws Exception {
            // Starts the thread
            delegate.submit(() -> { }).get(5, TimeUnit.SECONDS);
        }

        @Override
        public boolean isCurrentThread() {
            return Thread.currentThread() == thread;
        }

        @Override
        public void execute(Runnable command) {
            executions.incrementAndGet();
            delegate.execute(command);
        }
    }

    private static DefaultReactiveConnectionStatus<String> newReactiveStatus() {
        return new DefaultReactiveConnectionStatus<>("connection", ConnectionDefinition.DEFAULT, null, true);
    }

    private static DefaultConnectionStatus<String> newSyncStatus() {
        return new DefaultConnectionStatus<>("connection", ConnectionDefinition.DEFAULT, true, null);
    }

    private record OrderedSynchronization(int order, List<String> events) implements ConnectionSynchronization {

        @Override
        public void executionComplete() {
            events.add(String.valueOf(order));
        }

        @Override
        public int getOrder() {
            return order;
        }
    }

    private record OrderedReactiveSynchronization(int order,
                                                  List<String> events) implements ReactiveConnectionSynchronization, Ordered {

        @Override
        public Publisher<Void> onComplete() {
            return Mono.fromRunnable(() -> events.add(String.valueOf(order)));
        }

        @Override
        public int getOrder() {
            return order;
        }
    }
}
