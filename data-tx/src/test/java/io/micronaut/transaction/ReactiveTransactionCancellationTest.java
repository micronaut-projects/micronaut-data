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
package io.micronaut.transaction;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.reactive.DefaultReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactiveConnectionStatus;
import io.micronaut.data.connection.reactive.ReactiveConnectionSynchronization;
import io.micronaut.data.connection.reactive.ReactorConnectionOperations;
import io.micronaut.transaction.exceptions.UnexpectedRollbackException;
import io.micronaut.transaction.support.AbstractReactorTransactionOperations;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.reactivestreams.Publisher;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * What happens to a reactive transaction when its subscriber cancels, for example by taking the first result only.
 */
// A coordination failure makes a test wait for a connection that is never released: fail it instead of hanging
@Timeout(60)
class ReactiveTransactionCancellationTest {

    private static final String C1 = "CONNECTION_1";
    private static final String PLAIN_STATEMENT = "PLAIN STATEMENT ";
    private static final String TX_WORK = "TX WORK ";

    private final OpLogger opLogger = new OpLogger();
    private final ReactiveConnManager connectionManager = new ReactiveConnManager(opLogger);
    private final TxManager txManager = new TxManager(connectionManager, opLogger);

    @Test
    void cancelledTransactionIsCommitted() {
        String result = txManager.withTransactionFlux(status -> Flux.just("first", "second")).next().block();

        assertEquals("first", result);
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "COMMIT TX " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void cancelledTransactionWithAFailedJoinedScopeIsRolledBack() {
        Logger logger = (Logger) LoggerFactory.getLogger(DefaultReactiveConnectionStatus.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String result = txManager.withTransactionFlux(outer ->
                txManager.<String>withTransactionFlux(inner -> Flux.error(new IllegalStateException("inner")))
                    .onErrorResume(IllegalStateException.class, e -> Flux.just("recovered", "more"))
            ).next().block();

            // The subscriber cancelled after the first result: the unexpected rollback can only be logged
            assertEquals("recovered", result);
            assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "ROLLBACK TX " + C1, "CLOSE " + C1), opLogger.getLogs());
            List<ILoggingEvent> warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
            assertEquals(1, warnings.size());
            assertEquals(UnexpectedRollbackException.class.getName(), warnings.get(0).getThrowableProxy().getClassName());
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void cancelledTransactionMarkedAsRollbackOnlyIsRolledBackWithoutAWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(DefaultReactiveConnectionStatus.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String result = txManager.withTransactionFlux(status -> {
                status.setRollbackOnly();
                return Flux.just("first", "second");
            }).next().block();

            assertEquals("first", result);
            assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "ROLLBACK TX " + C1, "CLOSE " + C1), opLogger.getLogs());
            assertEquals(List.of(), appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList());
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void nextTransactionOnAReusedConnectionStartsAfterTheLateCancellationOfThePreviousOneIsCompleted() throws Exception {
        // The cancellation is scheduled on an executor that the test runs when it wants
        Queue<Runnable> heldTasks = new ConcurrentLinkedQueue<>();
        Scheduler held = Schedulers.fromExecutor(heldTasks::add);
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(first -> Flux.just("first", "second"))
                .cancelOn(held)
                .take(1)
                .concatWith(txManager.withTransactionFlux(next -> {
                    opLogger.add("NEXT WORK " + next.getConnection());
                    return Flux.just("next");
                }))
        ).collectList().toFuture();

        // The first transaction hasn't been cancelled yet: the next one doesn't start on the same connection
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1), opLogger.getLogs());
        assertFalse(result.isDone());

        Runnable task;
        while ((task = heldTasks.poll()) != null) {
            task.run();
        }

        assertEquals(List.of("first", "next"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, "COMMIT TX " + C1,
            "BEGIN TX " + C1, "NEXT WORK " + C1, "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionsOfConcurrentScopesReusingAConnectionRunOneAfterTheOther() throws Exception {
        Sinks.Empty<Void> firstHeld = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Flux.<String>merge(
                txManager.<String>withTransactionFlux(a -> {
                    opLogger.add("A WORK");
                    return firstHeld.asMono().thenReturn("a").flux();
                }),
                txManager.withTransactionFlux(b -> {
                    opLogger.add("B WORK");
                    return Flux.just("b");
                }).doOnSubscribe(subscription -> opLogger.add("B SUBSCRIBED"))
            )
        ).collectList().toFuture();

        // The second transaction is subscribed, but the first owns the connection: it hasn't begun
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "A WORK", "B SUBSCRIBED"), opLogger.getLogs());

        firstHeld.tryEmitEmpty();

        assertEquals(List.of("a", "b"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, "A WORK", "B SUBSCRIBED", "COMMIT TX " + C1,
            "BEGIN TX " + C1, "B WORK", "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void writeOfASiblingScopeWaitsForTheLateRollbackOfACancelledTransaction() throws Exception {
        // The cancellation is scheduled on an executor that the test runs when it wants
        Queue<Runnable> heldTasks = new ConcurrentLinkedQueue<>();
        Scheduler held = Schedulers.fromExecutor(heldTasks::add);
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(first -> {
                    first.setRollbackOnly();
                    return Flux.just("first", "second");
                })
                .cancelOn(held)
                .take(1)
                .concatWith(connectionManager.withConnectionMono(insert -> {
                    opLogger.add("INSERT " + insert.getConnection());
                    return Mono.just("inserted");
                }))
        ).collectList().toFuture();

        // The transaction still owns the connection: the insert would be rolled back with it
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1), opLogger.getLogs());
        assertFalse(result.isDone());

        runAll(heldTasks);

        assertEquals(List.of("first", "inserted"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "ROLLBACK TX " + C1, "INSERT " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionStartedByTheCompletionOfTheOwningTransactionDoesNotWaitForAQueuedOne() throws Exception {
        Sinks.Empty<Void> firstHeld = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Flux.<String>merge(
                txManager.<String>withTransactionFlux(a -> {
                    // Runs when the connection scope of the transaction completes, after its commit
                    ((ReactiveConnectionStatus<String>) a.getConnectionStatus()).registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
                        @Override
                        public Publisher<Void> onComplete() {
                            return txManager.withTransactionMono(c -> {
                                opLogger.add("C WORK " + c.getConnection());
                                return Mono.just("c");
                            }).then();
                        }
                    });
                    return firstHeld.asMono().thenReturn("a").flux();
                }),
                txManager.withTransactionFlux(b -> {
                    opLogger.add("B WORK " + b.getConnection());
                    return Flux.just("b");
                })
            )
        ).collectList().toFuture();

        // B is queued behind A
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1), opLogger.getLogs());

        firstHeld.tryEmitEmpty();

        // C runs in the subtree of A: it doesn't wait for B, which waits for A
        assertEquals(List.of("a", "b"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, "COMMIT TX " + C1,
            "BEGIN TX " + C1, "C WORK " + C1, "COMMIT TX " + C1,
            "BEGIN TX " + C1, "B WORK " + C1, "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionDoesNotWaitForARunningScopeWithoutATransaction() throws Exception {
        Sinks.Empty<Void> plainHeld = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Mono.zip(
                connectionManager.withConnectionMono(plain -> {
                    opLogger.add(PLAIN_STATEMENT + plain.getConnection());
                    return plainHeld.asMono().thenReturn("plain");
                }),
                txManager.withTransactionMono(tx -> {
                    opLogger.add(TX_WORK + tx.getConnection());
                    return Mono.just("tx");
                }),
                (plain, tx) -> List.of(plain, tx)
            ).flatMapIterable(values -> values)
        ).collectList().toFuture();

        // The running scope can depend on the transaction: the transaction doesn't wait for it (documented limitation)
        assertEquals(List.of("OPEN " + C1, PLAIN_STATEMENT + C1, "BEGIN TX " + C1, TX_WORK + C1, "COMMIT TX " + C1), opLogger.getLogs());

        plainHeld.tryEmitEmpty();

        assertEquals(List.of("plain", "tx"), result.get(5, TimeUnit.SECONDS));
    }

    @Test
    void transactionZippedWithAFluxWithoutATransactionDoesNotDeadlock() throws Exception {
        for (int prefetch : new int[] {1, 32}) {
            OpLogger log = new OpLogger();
            ReactiveConnManager connections = new ReactiveConnManager(log);
            TxManager transactions = new TxManager(connections, log);
            List<String> result = connections.withConnectionFlux(connection ->
                Flux.zip(
                    values -> (String) values[0] + values[1],
                    prefetch,
                    connections.withConnectionFlux(plain -> Flux.just("p1", "p2", "p3")),
                    transactions.withTransactionFlux(tx -> Flux.just("t1", "t2", "t3"))
                )
            ).collectList().toFuture().get(5, TimeUnit.SECONDS);

            assertEquals(List.of("p1t1", "p2t2", "p3t3"), result, () -> "prefetch " + prefetch);
            assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "COMMIT TX " + C1, "CLOSE " + C1), log.getLogs(), () -> "prefetch " + prefetch);
        }
    }

    @Test
    void scopesWithoutATransactionThatEachStartATransactionDoNotDeadlock() throws Exception {
        // Both scopes are running before either starts its transaction
        AtomicInteger arrived = new AtomicInteger();
        Sinks.Empty<Void> barrier = Sinks.empty();
        Function<String, Mono<String>> scope = name -> connectionManager.withConnectionMono(plain ->
            Mono.defer(() -> {
                if (arrived.incrementAndGet() == 2) {
                    barrier.tryEmitEmpty();
                }
                return barrier.asMono();
            }).then(txManager.withTransactionMono(tx -> {
                opLogger.add(name + " WORK " + tx.getConnection());
                return Mono.just(name);
            }))
        );

        List<String> result = connectionManager.withConnectionFlux(connection ->
            Flux.merge(scope.apply("A"), scope.apply("B"))
        ).collectList().toFuture().get(5, TimeUnit.SECONDS);

        assertEquals(2, result.size());
        // The transactions run one after the other
        List<String> log = opLogger.getLogs();
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, log.get(2), "COMMIT TX " + C1, "BEGIN TX " + C1, log.get(5), "COMMIT TX " + C1, "CLOSE " + C1), log);
        assertEquals(List.of("A WORK " + C1, "B WORK " + C1), List.of(log.get(2), log.get(5)).stream().sorted().toList());
    }

    @Test
    void transactionDoesNotWaitForTheScopeWithoutATransactionItRunsIn() throws Exception {
        List<String> result = connectionManager.withConnectionFlux(connection ->
            connectionManager.withConnectionFlux(enclosing ->
                txManager.withTransactionFlux(tx -> {
                    opLogger.add(TX_WORK + tx.getConnection());
                    return Flux.just("tx");
                })
            )
        ).collectList().toFuture().get(5, TimeUnit.SECONDS);

        assertEquals(List.of("tx"), result);
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, TX_WORK + C1, "COMMIT TX " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void scopeStartedByARunningScopeWaitsForATransactionThatAcquiredTheConnectionMeanwhile() throws Exception {
        Sinks.Empty<Void> plainHeld = Sinks.empty();
        Sinks.Empty<Void> txHeld = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Mono.zip(
                connectionManager.withConnectionMono(plain ->
                    // The nested scope acquires the connection after the transaction
                    plainHeld.asMono().then(connectionManager.withConnectionMono(nested -> {
                        opLogger.add("NESTED STATEMENT " + nested.getConnection());
                        return Mono.just("plain");
                    }))
                ),
                txManager.withTransactionMono(tx -> {
                    opLogger.add(TX_WORK + tx.getConnection());
                    return txHeld.asMono().thenReturn("tx");
                }),
                (plain, tx) -> List.of(plain, tx)
            ).flatMapIterable(values -> values)
        ).collectList().toFuture();

        plainHeld.tryEmitEmpty();

        // The transaction owns the connection: the nested statement isn't run in it
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, TX_WORK + C1), opLogger.getLogs());

        txHeld.tryEmitEmpty();

        assertEquals(List.of("plain", "tx"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, TX_WORK + C1, "COMMIT TX " + C1, "NESTED STATEMENT " + C1, "CLOSE " + C1),
            opLogger.getLogs());
    }

    private static void runAll(Queue<Runnable> tasks) {
        Runnable task;
        while ((task = tasks.poll()) != null) {
            task.run();
        }
    }

    @Test
    void connectionReusedByACancelledTransactionStaysOpenUntilTheCommitFinishes() throws Exception {
        Sinks.Empty<Void> commit = Sinks.empty();
        txManager.heldCommit = commit;
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(status -> Flux.just("first", "second")).take(1)
        ).collectList().toFuture();

        // The commit of the cancelled transaction is in progress: the connection isn't closed
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "COMMIT STARTED " + C1), opLogger.getLogs());
        assertFalse(result.isDone());

        commit.tryEmitEmpty();

        assertEquals(List.of("first"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "COMMIT STARTED " + C1, "COMMIT TX " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    /**
     * A transaction manager with the default handling of a cancelled transaction.
     */
    private static final class TxManager extends AbstractReactorTransactionOperations<String> {

        private final OpLogger opLogger;
        private Sinks.@Nullable Empty<Void> heldCommit;

        private TxManager(ReactorConnectionOperations<String> connectionOperations, OpLogger opLogger) {
            super(connectionOperations);
            this.opLogger = opLogger;
        }

        @Override
        protected Publisher<Void> beginTransaction(ConnectionStatus<String> connectionStatus, TransactionDefinition transactionDefinition) {
            return Mono.fromRunnable(() -> opLogger.add("BEGIN TX " + connectionStatus.getConnection()));
        }

        @Override
        protected Publisher<Void> commitTransaction(ConnectionStatus<String> connectionStatus, TransactionDefinition transactionDefinition) {
            Mono<Void> commit = Mono.fromRunnable(() -> opLogger.add("COMMIT TX " + connectionStatus.getConnection()));
            Sinks.Empty<Void> held = heldCommit;
            if (held == null) {
                return commit;
            }
            // An asynchronous commit that finishes when the test lets it
            return Mono.defer(() -> {
                opLogger.add("COMMIT STARTED " + connectionStatus.getConnection());
                return held.asMono().then(commit);
            });
        }

        @Override
        protected Publisher<Void> rollbackTransaction(ConnectionStatus<String> connectionStatus, TransactionDefinition transactionDefinition) {
            return Mono.fromRunnable(() -> opLogger.add("ROLLBACK TX " + connectionStatus.getConnection()));
        }
    }
}
