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

import io.micronaut.transaction.async.AsyncTransactionOperations;
import io.micronaut.transaction.async.AsyncUsingReactiveTransactionOperations;
import io.micronaut.transaction.async.AsyncUsingSyncTransactionOperations;
import io.micronaut.transaction.exceptions.OracleTransactionPriorityException;
import io.micronaut.transaction.exceptions.UnexpectedRollbackException;
import io.micronaut.transaction.impl.DefaultTransactionStatus;
import io.micronaut.transaction.reactive.ReactiveTransactionStatus;
import io.micronaut.transaction.support.DefaultTransactionDefinition;
import io.micronaut.transaction.support.TransactionUtil;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The behaviour of the asynchronous transaction operations implemented on top of
 * a synchronous and a reactive transaction manager.
 */
class AsyncTransactionOperationsTest {

    private static final String C1 = "CONNECTION_1";

    private static final List<String> NEW_TX = List.of("OPEN " + C1, "BEGIN TX " + C1, "COMMIT TX " + C1, "CLOSE " + C1);
    private static final List<String> ROLLED_BACK = List.of("OPEN " + C1, "BEGIN TX " + C1, "ROLLBACK TX " + C1, "CLOSE " + C1);

    @TestFactory
    List<DynamicTest> commitsWhenTheStageCompletes() {
        return forEachBackend(fixture -> {
            Object result = get(fixture.operations.withTransaction(status -> {
                assertTrue(status.isNewTransaction());
                assertEquals(C1, status.getConnection());
                return CompletableFuture.completedFuture("done");
            }));

            assertEquals("done", result);
            assertEquals(NEW_TX, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> rollsBackWhenTheStageFails() {
        return forEachBackend(fixture -> {
            IllegalStateException failure = new IllegalStateException("work");

            Throwable e = failureOf(fixture.operations.withTransaction(status -> CompletableFuture.failedFuture(failure)));

            assertSame(failure, e);
            assertEquals(ROLLED_BACK, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> rollsBackWhenTheHandlerThrows() {
        return forEachBackend(fixture -> {
            IllegalStateException failure = new IllegalStateException("work");

            Throwable e = failureOf(fixture.operations.withTransaction(status -> {
                throw failure;
            }));

            assertSame(failure, e);
            assertEquals(ROLLED_BACK, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> failureThatDoesNotRollBack() {
        return forEachBackend(fixture -> {
            DefaultTransactionDefinition noRollback = new DefaultTransactionDefinition();
            noRollback.setDontRollbackOn(List.of(IllegalStateException.class));
            IllegalStateException failure = new IllegalStateException("work");

            Throwable e = failureOf(fixture.operations.withTransaction(noRollback, status -> CompletableFuture.failedFuture(failure)));

            assertSame(failure, e);
            assertEquals(NEW_TX, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> failureThatIsNotInTheRollbackOnRules() {
        return forEachBackend(fixture -> {
            DefaultTransactionDefinition rollbackOnOther = new DefaultTransactionDefinition();
            rollbackOnOther.setRollbackOn(List.of(IllegalArgumentException.class));
            IllegalStateException failure = new IllegalStateException("work");

            Throwable e = failureOf(fixture.operations.withTransaction(rollbackOnOther, status -> CompletableFuture.failedFuture(failure)));

            assertSame(failure, e);
            assertEquals(NEW_TX, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> failureThatDoesNotRollBackInARollbackOnlyTransaction() {
        return forEachBackend(fixture -> {
            DefaultTransactionDefinition noRollback = new DefaultTransactionDefinition();
            noRollback.setDontRollbackOn(List.of(IllegalStateException.class));
            IllegalStateException failure = new IllegalStateException("work");

            Throwable e = failureOf(fixture.operations.withTransaction(noRollback, status -> {
                status.setRollbackOnly();
                return CompletableFuture.failedFuture(failure);
            }));

            assertSame(failure, e);
            assertEquals(ROLLED_BACK, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> failureThatDoesNotRollBackWrappedInACompletionException() {
        return forEachBackend(fixture -> {
            DefaultTransactionDefinition noRollback = new DefaultTransactionDefinition();
            noRollback.setDontRollbackOn(List.of(IllegalStateException.class));
            IllegalStateException failure = new IllegalStateException("work");

            // A dependent stage reports the failure wrapped in a CompletionException
            Throwable e = failureOf(fixture.operations.withTransaction(noRollback, status ->
                CompletableFuture.completedFuture("value").thenApply(value -> {
                    throw failure;
                })
            ));

            assertSame(failure, e);
            assertEquals(NEW_TX, fixture.log());
        });
    }

    @TestFactory
    List<DynamicTest> rollbackRuleThatThrows() {
        return forEachBackend(fixture -> {
            IllegalArgumentException ruleFailure = new IllegalArgumentException("rule");
            DefaultTransactionDefinition failingRule = new DefaultTransactionDefinition() {
                @Override
                public boolean rollbackOn(Throwable e) {
                    throw ruleFailure;
                }
            };
            IllegalStateException failure = new IllegalStateException("work");

            CompletableFuture<Object> result = fixture.operations.withTransaction(failingRule, status -> CompletableFuture.failedFuture(failure))
                .toCompletableFuture();

            // The caller doesn't wait for a transaction that is left open: the work is rolled back
            Throwable e = assertThrows(ExecutionException.class, () -> result.get(10, TimeUnit.SECONDS)).getCause();
            assertSame(failure, e);
            assertTrue(List.of(e.getSuppressed()).contains(ruleFailure));
            assertEquals(ROLLED_BACK, fixture.log());
        });
    }

    @Test
    void oraclePriorityRollbackOfAFailedStageIsRolledBackWhateverTheRollbackRules() {
        OpLogger opLogger = new OpLogger();
        SyncConnManager connectionManager = new SyncConnManager(opLogger);
        AsyncTransactionOperations<String> operations = new AsyncUsingSyncTransactionOperations<>(new SyncTxManager(connectionManager, opLogger) {
            @Override
            protected boolean isOracleTransactionPriorityRollback(DefaultTransactionStatus<String> transaction, Throwable throwable) {
                // The vendor-aware detection of the manager, as for an Oracle JDBC connection
                return TransactionUtil.isOraclePriorityRollback(throwable);
            }
        });
        DefaultTransactionDefinition noRollback = new DefaultTransactionDefinition();
        noRollback.setDontRollbackOn(List.of(SQLException.class));
        SQLException driverFailure = new SQLException("ORA-63300: transaction automatically rolled back", "61000", 63300);

        Throwable e = failureOf(operations.withTransaction(noRollback, status -> CompletableFuture.failedFuture(driverFailure)));

        // Oracle requires the rollback to be acknowledged, even when the definition opts out of rolling back
        assertInstanceOf(OracleTransactionPriorityException.class, e);
        assertSame(driverFailure, e.getCause());
        assertEquals(ROLLED_BACK, opLogger.getLogs());
    }

    @TestFactory
    List<DynamicTest> recoveredFailureOfAJoinedScope() {
        return forEachBackend(fixture -> {
            Supplier<CompletionStage<String>> work = () -> fixture.operations.withTransaction(outer ->
                fixture.operations.<String>withTransaction(inner -> {
                        assertEquals(false, inner.isNewTransaction());
                        return CompletableFuture.failedFuture(new IllegalStateException("inner"));
                    })
                    .exceptionally(e -> "recovered")
            );

            // The failure marks the transaction as rollback-only and fails the commit
            assertInstanceOf(UnexpectedRollbackException.class, failureOf(work.get()));
            assertEquals(ROLLED_BACK, fixture.log());
        });
    }

    @Test
    void theWorkIsCancelledBeforeWhatIsChainedToTheFutureRuns() {
        OpLogger opLogger = new OpLogger();
        AsyncTransactionOperations<String> operations = new AsyncUsingReactiveTransactionOperations<>(
            new ReactiveTxManager(new ReactiveConnManager(opLogger), opLogger), true);
        CompletableFuture<String> work = new CompletableFuture<>();
        List<Boolean> cancelled = new ArrayList<>();

        CompletableFuture<String> result = operations.withTransaction(status -> work).toCompletableFuture();
        result.whenComplete((ignored, failure) -> cancelled.add(work.isCancelled()));

        assertEquals(true, result.cancel(true));
        assertEquals(List.of(true), cancelled);
    }

    @Test
    void aSecondCallerThatCancelsDoesNotOvertakeTheFirst() throws Exception {
        OpLogger opLogger = new OpLogger();
        CountDownLatch cancelling = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        ReactiveTxManager transactions = new ReactiveTxManager(new ReactiveConnManager(opLogger), opLogger) {
            @Override
            protected void markFailedByJoinedScope(ReactiveTransactionStatus<String> existing) {
                cancelling.countDown();
                awaitLatch(goOn);
                super.markFailedByJoinedScope(existing);
            }
        };
        AsyncTransactionOperations<String> operations = new AsyncUsingReactiveTransactionOperations<>(transactions, true);
        AtomicReference<CompletableFuture<String>> joined = new AtomicReference<>();
        CompletableFuture<String> outer = operations.withTransaction(status -> {
            joined.set(operations.withTransaction(ignored -> new CompletableFuture<String>()).toCompletableFuture());
            return joined.get().exceptionally(failure -> "recovered");
        }).toCompletableFuture();

        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> joined.get().cancel(true), AsyncTransactionOperationsTest::inThread);
        awaitLatch(cancelling);
        CountDownLatch secondStarted = new CountDownLatch(1);
        CompletableFuture<Boolean> second = CompletableFuture.supplyAsync(() -> {
            secondStarted.countDown();
            return joined.get().cancel(true);
        }, AsyncTransactionOperationsTest::inThread);
        awaitLatch(secondStarted);
        try {
            assertThrows(TimeoutException.class, () -> second.get(300, TimeUnit.MILLISECONDS));
        } finally {
            goOn.countDown();
        }

        assertEquals(true, first.get(5, TimeUnit.SECONDS));
        assertEquals(true, second.get(5, TimeUnit.SECONDS));
        assertInstanceOf(UnexpectedRollbackException.class, failureOf(outer));
        assertEquals(ROLLED_BACK, opLogger.getLogs());
    }

    private static void inThread(Runnable task) {
        new Thread(task).start();
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void theWorkIsLeftToFinishWhereACancelledTransactionIsCommitted() {
        OpLogger opLogger = new OpLogger();
        AsyncTransactionOperations<String> operations = new AsyncUsingReactiveTransactionOperations<>(
            new ReactiveTxManager(new ReactiveConnManager(opLogger), opLogger));
        CompletableFuture<String> work = new CompletableFuture<>();

        CompletableFuture<String> result = operations.withTransaction(status -> work).toCompletableFuture();

        assertEquals(true, result.cancel(true));
        assertEquals(false, work.isCancelled());
    }

    private static <T> T get(CompletionStage<T> stage) {
        try {
            return stage.toCompletableFuture().get();
        } catch (InterruptedException | ExecutionException e) {
            throw new AssertionError(e);
        }
    }

    private static Throwable failureOf(CompletionStage<?> stage) {
        return assertThrows(ExecutionException.class, () -> stage.toCompletableFuture().get()).getCause();
    }

    private static List<DynamicTest> forEachBackend(Consumer<Fixture> test) {
        List<DynamicTest> tests = new ArrayList<>();
        for (Backend backend : Backend.values()) {
            tests.add(DynamicTest.dynamicTest(backend.name(), () -> test.accept(new Fixture(backend))));
        }
        return tests;
    }

    private enum Backend {
        SYNC, REACTIVE
    }

    private static final class Fixture {

        private final OpLogger opLogger = new OpLogger();
        private final AsyncTransactionOperations<String> operations;

        private Fixture(Backend backend) {
            if (backend == Backend.SYNC) {
                operations = new AsyncUsingSyncTransactionOperations<>(new SyncTxManager(new SyncConnManager(opLogger), opLogger));
            } else {
                operations = new AsyncUsingReactiveTransactionOperations<>(new ReactiveTxManager(new ReactiveConnManager(opLogger), opLogger));
            }
        }

        List<String> log() {
            return opLogger.getLogs();
        }
    }
}
