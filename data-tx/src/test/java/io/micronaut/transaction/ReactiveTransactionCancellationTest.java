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
import io.micronaut.data.connection.exceptions.ConnectionException;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What happens to a reactive transaction when its subscriber cancels, for example by taking the first result only.
 */
// A coordination failure makes a test wait for a connection that is never released: fail it instead of hanging
@Timeout(60)
class ReactiveTransactionCancellationTest {

    private static final String C1 = "CONNECTION_1";
    private static final String PLAIN_STATEMENT = "PLAIN STATEMENT ";
    private static final String TX_WORK = "TX WORK ";
    private static final String COMMIT_STARTED = "COMMIT STARTED ";
    private static final String NEXT_REJECTED = "NEXT REJECTED";
    private static final String INSERT_REJECTED = "INSERT REJECTED";
    private static final String FIRST_WORK = "FIRST WORK ";
    private static final String SECOND_WORK = "SECOND WORK ";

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
    void nextTransactionOnAReusedConnectionIsRejectedBeforeTheLateCancellationOfThePreviousOneArrives() throws Exception {
        // The cancellation is scheduled on an executor that the test runs when it wants
        Queue<Runnable> heldTasks = new ConcurrentLinkedQueue<>();
        Scheduler held = Schedulers.fromExecutor(heldTasks::add);
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(first -> Flux.just("first", "second"))
                .cancelOn(held)
                .take(1)
                .concatWith(rejectionLogged("NEXT", txManager.withTransactionFlux(next -> {
                    opLogger.add("NEXT WORK " + next.getConnection());
                    return Flux.just("next");
                })))
        ).collectList().toFuture();

        // The first transaction hasn't been cancelled yet: the next one fails instead of running in it
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, NEXT_REJECTED), opLogger.getLogs());
        assertFalse(result.isDone());

        runAll(heldTasks);

        assertEquals(List.of("first", "NEXT rejected"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, NEXT_REJECTED, "COMMIT TX " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void nextTransactionOnAReusedConnectionStartsOnceTheCommitOfTheCancelledPreviousOneHasFinished() throws Exception {
        Sinks.Empty<Void> commit = Sinks.empty();
        txManager.heldCommit = commit;
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(first -> Flux.just("first", "second"))
                .take(1)
                .concatWith(txManager.withTransactionFlux(next -> {
                    opLogger.add("NEXT WORK " + next.getConnection());
                    return Flux.just("next");
                }))
        ).collectList().toFuture();

        // The work of the first transaction has ended: the next one waits for its commit
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1), opLogger.getLogs());
        assertFalse(result.isDone());

        commit.tryEmitEmpty();

        assertEquals(List.of("first", "next"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "BEGIN TX " + C1, "NEXT WORK " + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void writeOfASiblingScopeIsRejectedBeforeTheLateRollbackOfACancelledTransaction() throws Exception {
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
                .concatWith(rejectionLogged("INSERT", connectionManager.withConnectionFlux(insert -> {
                    opLogger.add("INSERT " + insert.getConnection());
                    return Flux.just("inserted");
                })))
        ).collectList().toFuture();

        // The transaction still owns the connection: the insert fails instead of being rolled back with it
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, INSERT_REJECTED), opLogger.getLogs());
        assertFalse(result.isDone());

        runAll(heldTasks);

        assertEquals(List.of("first", "INSERT rejected"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, INSERT_REJECTED, "ROLLBACK TX " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void writeAndTransactionThatOverlapWithARunningTransactionAreRejected() throws Exception {
        Sinks.Empty<Void> firstHeld = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Flux.<String>merge(
                txManager.<String>withTransactionFlux(a -> firstHeld.asMono().thenReturn("a").flux()),
                rejectionLogged("INSERT", connectionManager.withConnectionFlux(insert -> {
                    opLogger.add("INSERT " + insert.getConnection());
                    return Flux.just("inserted");
                })),
                rejectionLogged("B", txManager.withTransactionFlux(b -> {
                    b.setRollbackOnly();
                    opLogger.add("B WORK " + b.getConnection());
                    return Flux.just("b");
                }))
            )
        ).collectList().toFuture();

        // Neither the insert nor the transaction B run in the transaction A, nor wait for it
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, INSERT_REJECTED, "B REJECTED"), opLogger.getLogs());

        firstHeld.tryEmitEmpty();

        assertEquals(List.of("INSERT rejected", "B rejected", "a"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, INSERT_REJECTED, "B REJECTED", "COMMIT TX " + C1, "CLOSE " + C1),
            opLogger.getLogs());
    }

    @Test
    void writeQueuedBeforeATransactionBehindACompletingOneRunsOutsideIt() throws Exception {
        Sinks.Empty<Void> commit = Sinks.empty();
        txManager.heldCommit = commit;
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(a -> Flux.just("a", "a2"))
                .take(1)
                .concatWith(Flux.merge(
                    connectionManager.withConnectionFlux(insert -> {
                        opLogger.add("INSERT " + insert.getConnection());
                        return Flux.just("inserted");
                    }),
                    txManager.withTransactionFlux(b -> {
                        b.setRollbackOnly();
                        opLogger.add("B WORK " + b.getConnection());
                        return Flux.just("b");
                    })
                ))
        ).collectList().toFuture();

        // The commit of A is in progress: the insert and B wait for it
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1), opLogger.getLogs());

        commit.tryEmitEmpty();

        // The insert ran before B began: the rollback of B doesn't undo it
        assertEquals(List.of("a", "inserted", "b"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "INSERT " + C1, "BEGIN TX " + C1, "B WORK " + C1, "ROLLBACK TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void secondTransactionOnAReusedConnectionIsRejectedWhileTheFirstRuns() {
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
                })
            )
        ).collectList().toFuture();

        // Fails without waiting for the first transaction, which is cancelled
        assertRejected(result);
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "A WORK", "COMMIT TX " + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionStartedByTheCompletionOfTheOwningTransactionIsNotRejected() throws Exception {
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
                rejectionLogged("B", txManager.withTransactionFlux(b -> {
                    opLogger.add("B WORK " + b.getConnection());
                    return Flux.just("b");
                }))
            )
        ).collectList().toFuture();

        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "B REJECTED"), opLogger.getLogs());

        firstHeld.tryEmitEmpty();

        // C runs in the subtree of A
        assertEquals(List.of("B rejected", "a"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, "B REJECTED", "COMMIT TX " + C1,
            "BEGIN TX " + C1, "C WORK " + C1, "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionIsRejectedWhileAScopeWithoutATransactionUsesTheConnection() {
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

        // The statements of the running scope would end up in the transaction: it fails without waiting
        assertRejected(result);
        assertEquals(List.of("OPEN " + C1, PLAIN_STATEMENT + C1, "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionZippedWithAFluxWithoutATransactionIsRejected() {
        // Both streams have more rows than zip prefetches: neither can finish before the other starts
        List<String> plainRows = IntStream.rangeClosed(1, 40).mapToObj(i -> "p" + i).toList();
        List<String> txRows = IntStream.rangeClosed(1, 40).mapToObj(i -> "t" + i).toList();
        for (int prefetch : new int[] {1, 32}) {
            for (boolean transactionFirst : new boolean[] {false, true}) {
                OpLogger log = new OpLogger();
                ReactiveConnManager connections = new ReactiveConnManager(log);
                TxManager transactions = new TxManager(connections, log);
                Flux<String> plain = connections.withConnectionFlux(status -> Flux.fromIterable(plainRows));
                Flux<String> tx = transactions.withTransactionFlux(status -> Flux.fromIterable(txRows));
                CompletableFuture<List<String>> result = connections.withConnectionFlux(connection ->
                    Flux.zip(
                        values -> (String) values[0] + values[1],
                        prefetch,
                        transactionFirst ? tx : plain,
                        transactionFirst ? plain : tx
                    )
                ).collectList().toFuture();

                String description = "prefetch " + prefetch + ", transaction first " + transactionFirst;
                ExecutionException failure = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS), description);
                assertInstanceOf(ConnectionException.class, failure.getCause(), description);
                assertEquals("CLOSE " + C1, log.getLogs().get(log.getLogs().size() - 1), description);
            }
        }
    }

    @Test
    void scopesWithoutATransactionThatEachStartATransactionAreRejected() {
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

        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Flux.merge(scope.apply("A"), scope.apply("B"))
        ).collectList().toFuture();

        assertRejected(result);
        assertEquals(List.of("OPEN " + C1, "CLOSE " + C1), opLogger.getLogs());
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
    void transactionsThatFollowOneAnotherInTheCompletionOfAScopeCommitInOrder() throws Exception {
        Sinks.Empty<Void> commit = Sinks.empty();
        txManager.heldCommit = commit;
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            connectionManager.withConnectionFlux(plain -> {
                completedWith(plain, txManager.withTransactionMono(first -> {
                    opLogger.add(FIRST_WORK + first.getConnection());
                    return Mono.just("first");
                }).then(txManager.withTransactionMono(second -> {
                    opLogger.add(SECOND_WORK + second.getConnection());
                    return Mono.just("second");
                })));
                return Flux.just("plain");
            })
        ).collectList().toFuture();

        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, FIRST_WORK + C1, COMMIT_STARTED + C1), opLogger.getLogs());

        // The first transaction ends before the second one starts: the second one doesn't find it completing
        commit.tryEmitEmpty();

        assertEquals(List.of("plain"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, FIRST_WORK + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "BEGIN TX " + C1, SECOND_WORK + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    @Test
    void transactionThatFollowsAScopeWithoutATransactionInTheCompletionOfAScopeRuns() throws Exception {
        List<String> result = connectionManager.withConnectionFlux(connection ->
            connectionManager.withConnectionFlux(plain -> {
                completedWith(plain, connectionManager.withConnectionMono(first -> {
                    opLogger.add(FIRST_WORK + first.getConnection());
                    return Mono.just("first");
                }).then(txManager.withTransactionMono(second -> {
                    opLogger.add(SECOND_WORK + second.getConnection());
                    return Mono.just("second");
                })));
                return Flux.just("plain");
            })
        ).collectList().toFuture().get(5, TimeUnit.SECONDS);

        assertEquals(List.of("plain"), result);
        assertEquals(List.of("OPEN " + C1, FIRST_WORK + C1, "BEGIN TX " + C1, SECOND_WORK + C1, "COMMIT TX " + C1, "CLOSE " + C1),
            opLogger.getLogs());
    }

    @Test
    void transactionsThatFollowOneAnotherOnAReusedConnectionCommitInOrder() throws Exception {
        Sinks.Empty<Void> commit = Sinks.empty();
        txManager.heldCommit = commit;
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionMono(first -> {
                opLogger.add(FIRST_WORK + first.getConnection());
                return Mono.just("first");
            }).then(txManager.withTransactionMono(second -> {
                opLogger.add(SECOND_WORK + second.getConnection());
                return Mono.just("second");
            })).flux()
        ).collectList().toFuture();

        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, FIRST_WORK + C1, COMMIT_STARTED + C1), opLogger.getLogs());

        commit.tryEmitEmpty();

        assertEquals(List.of("second"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of(
            "OPEN " + C1, "BEGIN TX " + C1, FIRST_WORK + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "BEGIN TX " + C1, SECOND_WORK + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1,
            "CLOSE " + C1), opLogger.getLogs());
    }

    /**
     * Runs the work when the scope completes, as a synchronization.
     */
    private static void completedWith(ConnectionStatus<String> scope, Mono<String> work) {
        ((ReactiveConnectionStatus<String>) scope).registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            public Publisher<Void> onComplete() {
                return work.then();
            }
        });
    }

    @Test
    void transactionsStartedByTheCompletionsOfSiblingScopesDoNotWaitForEachOther() throws Exception {
        // Both scopes are completing before either completion starts its transaction
        AtomicInteger arrived = new AtomicInteger();
        Sinks.Empty<Void> barrier = Sinks.empty();
        Function<String, Mono<String>> scope = name -> connectionManager.withConnectionMono(plain -> {
            ((ReactiveConnectionStatus<String>) plain).registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
                @Override
                public Publisher<Void> onComplete() {
                    return Mono.defer(() -> {
                        if (arrived.incrementAndGet() == 2) {
                            barrier.tryEmitEmpty();
                        }
                        return barrier.asMono();
                    }).thenMany(rejectionLogged(name, txManager.withTransactionFlux(tx -> {
                        opLogger.add(name + " WORK " + tx.getConnection());
                        return Flux.just(name);
                    }))).then();
                }
            });
            return Mono.just(name);
        });

        List<String> result = connectionManager.withConnectionFlux(connection ->
            Flux.merge(scope.apply("A"), scope.apply("B"))
        ).collectList().toFuture().get(5, TimeUnit.SECONDS);

        // The transaction of A would wait for B, whose completion waits for its own transaction: A is rejected
        assertEquals(List.of("A", "B"), result);
        assertEquals(List.of("OPEN " + C1, "A REJECTED", "BEGIN TX " + C1, "B WORK " + C1, "COMMIT TX " + C1, "CLOSE " + C1),
            opLogger.getLogs());
    }

    @Test
    void scopeRunningBesideTheCommitOfACompletedTransactionIsRejected() throws Exception {
        Sinks.Empty<Void> commit = Sinks.empty();
        txManager.heldCommit = commit;
        Sinks.Empty<Void> startInsert = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            Flux.<String>merge(
                txManager.<String>withTransactionFlux(a -> Flux.just("a")),
                startInsert.asMono().thenMany(rejectionLogged("INSERT", connectionManager.withConnectionFlux(insert -> {
                    opLogger.add("INSERT " + insert.getConnection());
                    return Flux.just("inserted");
                })))
            )
        ).collectList().toFuture();

        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1), opLogger.getLogs());

        // The commit of a transaction that completed is part of its work
        startInsert.tryEmitEmpty();

        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1, INSERT_REJECTED), opLogger.getLogs());

        commit.tryEmitEmpty();

        assertEquals(List.of("a", "INSERT rejected"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1, INSERT_REJECTED, "COMMIT TX " + C1, "CLOSE " + C1),
            opLogger.getLogs());
    }

    @Test
    void scopesWithinATransactionShareItsConnection() throws Exception {
        Sinks.Empty<Void> firstHeld = Sinks.empty();
        CompletableFuture<List<String>> result = connectionManager.withConnectionFlux(connection ->
            txManager.withTransactionFlux(tx -> Flux.<String>merge(
                connectionManager.<String>withConnectionFlux(first -> {
                    opLogger.add("FIRST " + first.getConnection());
                    return firstHeld.asMono().thenReturn("first").flux();
                }),
                connectionManager.withConnectionFlux(second -> {
                    opLogger.add("SECOND " + second.getConnection());
                    return Flux.just("second");
                })
            ))
        ).collectList().toFuture();

        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "FIRST " + C1, "SECOND " + C1), opLogger.getLogs());

        firstHeld.tryEmitEmpty();

        assertEquals(List.of("second", "first"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, "FIRST " + C1, "SECOND " + C1, "COMMIT TX " + C1, "CLOSE " + C1),
            opLogger.getLogs());
    }

    /**
     * Logs the rejection of a scope that overlaps with another one, and emits it instead of failing.
     */
    private Flux<String> rejectionLogged(String name, Flux<String> scope) {
        return scope.onErrorResume(ConnectionException.class, rejection -> {
            opLogger.add(name + " REJECTED");
            return Flux.just(name + " rejected");
        });
    }

    private static void assertRejected(CompletableFuture<?> result) {
        ExecutionException failure = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
        ConnectionException rejection = assertInstanceOf(ConnectionException.class, failure.getCause());
        assertTrue(rejection.getMessage().contains("REQUIRES_NEW"), rejection::getMessage);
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
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1), opLogger.getLogs());
        assertFalse(result.isDone());

        commit.tryEmitEmpty();

        assertEquals(List.of("first"), result.get(5, TimeUnit.SECONDS));
        assertEquals(List.of("OPEN " + C1, "BEGIN TX " + C1, COMMIT_STARTED + C1, "COMMIT TX " + C1, "CLOSE " + C1), opLogger.getLogs());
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
                opLogger.add(COMMIT_STARTED + connectionStatus.getConnection());
                return held.asMono().then(commit);
            });
        }

        @Override
        protected Publisher<Void> rollbackTransaction(ConnectionStatus<String> connectionStatus, TransactionDefinition transactionDefinition) {
            return Mono.fromRunnable(() -> opLogger.add("ROLLBACK TX " + connectionStatus.getConnection()));
        }
    }
}
