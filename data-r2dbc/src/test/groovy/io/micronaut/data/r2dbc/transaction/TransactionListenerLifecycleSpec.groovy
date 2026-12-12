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
package io.micronaut.data.r2dbc.transaction

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.connection.reactive.ReactiveConnectionStatus
import io.micronaut.data.connection.reactive.ReactiveConnectionSynchronization
import io.micronaut.data.r2dbc.connection.DefaultR2dbcReactorConnectionOperations
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.support.DefaultTransactionDefinition
import io.micronaut.transaction.support.ReactiveTransactionExecutionListener
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Singleton
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The synchronizations of a listener follow the lifecycle of the connection, unless the listener's synchronizations
 * belong to the transaction, as the reset of the Oracle transaction priority does.
 */
class TransactionListenerLifecycleSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run([
            'transaction-listener-lifecycle-spec': true,
            'r2dbc.datasources.default.url'      : "r2dbc:h2:mem:///transactionlistenerlifecycle;DB_CLOSE_DELAY=-1",
            'r2dbc.datasources.default.username' : '',
            'r2dbc.datasources.default.password' : '',
            'r2dbc.datasources.default.dialect'  : 'h2'
    ])

    @Shared
    DefaultR2dbcReactorConnectionOperations connectionOperations = context.getBean(DefaultR2dbcReactorConnectionOperations)

    @Shared
    DefaultR2dbcReactorTransactionOperations transactionOperations = context.getBean(R2dbcReactorTransactionOperations) as DefaultR2dbcReactorTransactionOperations

    @Shared
    LifecycleEvents events = context.getBean(LifecycleEvents)

    void setupSpec() {
        execute("CREATE TABLE IF NOT EXISTS lifecycle_note (id INT PRIMARY KEY)")
    }

    void setup() {
        execute("DELETE FROM lifecycle_note")
        events.clear()
        events.completeDelay = null
        events.rollbackDelay = null
        events.commitDelay = null
        transactionOperations.claimReleasedHook.set(null)
        // Independent of the previous feature
        transactionOperations.listenerConnectionStatuses.clear()
    }

    void "a listener that registers only onError and onClose keeps its cleanup when the transaction fails"() {
        when:
            Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                Mono.error(new IllegalStateException("failed"))
            }).blockLast()

        then:
            thrown(IllegalStateException)
            events.connection == ["onError failed", "onClose", "afterClose"]
            events.transaction == ["onComplete"]
            transactionOperations.listenerConnectionStatuses.isEmpty()
    }

    void "a listener's synchronizations run with the connection when the transaction commits"() {
        when:
            Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status -> Mono.just(1) }).blockLast()

        then:
            events.connection == ["onComplete", "onClose", "afterClose"]
            events.transaction == ["onComplete"]
            transactionOperations.listenerConnectionStatuses.isEmpty()
    }

    void "a cancelled transaction on a connection of an outer scope completes, and its transaction-bound synchronizations run"() {
        when:
            def first = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer ->
                    Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                        insert(status.connection, 1).thenMany(Flux.just("first", "second"))
                    }).take(1)
            ).blockLast()

        then: "the transaction is committed, its synchronizations ran before the scope closed the connection and it is no longer tracked"
            first == "first"
            events.transaction == ["onComplete"]
            transactionOperations.listenerConnectionStatuses.isEmpty()
            transactionOperations.transactionClaims.isEmpty()
            countRows() == 1
    }

    void "the scope that owns the connection closes it after the completion of a cancelled transaction"() {
        given: "a synchronization of the transaction that takes a while"
            events.completeDelay = Duration.ofMillis(300)

        when:
            def first = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer ->
                    Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                        Flux.just("first", "second")
                    }).take(1)
            ).blockLast()

        then:
            first == "first"
            events.order == ["begin", "commit", "onComplete", "close"]
    }

    void "the next transaction on the connection of an outer scope begins after the completion of a cancelled transaction"() {
        given: "a synchronization of the transaction that takes a while"
            events.completeDelay = Duration.ofMillis(300)

        when: "the outer scope begins the next transaction right after the cancel"
            def values = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer ->
                    Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                        Flux.just("first", "second")
                    }).take(1).concatWith(Flux.defer(() -> {
                        events.completeDelay = null
                        return transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status -> Mono.just("next") }
                    }))
            ).collectList().block()

        then:
            values == ["first", "next"]
            events.order == ["begin", "commit", "onComplete", "begin", "commit", "onComplete", "close"]
    }

    void "the next use of the connection of an outer scope runs after the completion of a cancelled transaction"() {
        given: "a synchronization of the transaction that takes a while"
            events.completeDelay = Duration.ofMillis(300)

        when: "the outer scope uses the connection right after the cancel"
            def values = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer ->
                    Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                        Flux.just("first", "second")
                    }).take(1).concatWith(connectionOperations.withConnectionMono(ConnectionDefinition.DEFAULT, status ->
                        Mono.fromCallable {
                            events.order << "next"
                            return "next"
                        }
                    ))
            ).collectList().block()

        then:
            values == ["first", "next"]
            events.order == ["begin", "commit", "onComplete", "next", "close"]
    }

    void "the next transaction on the connection of an outer scope, cancelled during its rollback, isn't committed"() {
        given: "a commit that completes asynchronously, and a rollback that takes a while"
            events.commitDelay = Duration.ofMillis(100)
            events.rollbackDelay = Duration.ofMillis(300)
            def rollingBack = new CountDownLatch(1)
            events.rollingBack = rollingBack
            def closed = new CountDownLatch(1)
            events.closed = closed
            Flux<Object> transactions = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer ->
                    Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status -> Mono.just("first") })
                            .concatWith(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                                Mono.error(new IllegalStateException("failed"))
                            }))

        when: "the second transaction, begun right after the commit of the first, is cancelled while it is rolled back"
            def subscription = transactions.subscribe(value -> {}, error -> {})
            assert rollingBack.await(10, TimeUnit.SECONDS)
            subscription.dispose()

        then: "only the first transaction is committed"
            closed.await(10, TimeUnit.SECONDS)
            events.order == ["begin", "commit", "onComplete", "begin", "rollback", "rolled back", "onComplete", "close"]
            transactionOperations.transactionClaims.isEmpty()
    }

    void "a transaction cancelled when its claim is released after the rollback isn't committed"() {
        given: "a cancellation exactly when the claim of the rolled back transaction is released"
            List<String> orderAtCancel = []
            transactionOperations.claimReleasedHook.set({ status ->
                transactionOperations.claimReleasedHook.set(null)
                orderAtCancel.addAll(events.order)
                Mono.from(transactionOperations.doCancel(status)).block()
            } as java.util.function.Consumer)

        when:
            Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                Mono.error(new IllegalStateException("failed"))
            }).blockLast()

        then: "the transaction is complete when the claim is released, and nothing is committed"
            thrown(IllegalStateException)
            orderAtCancel == ["begin", "rollback", "rolled back", "onComplete"]
            events.order == ["begin", "rollback", "rolled back", "onComplete", "close"]
            transactionOperations.transactionClaims.isEmpty()
    }

    void "a transaction cancelled during its rollback isn't committed"() {
        given: "a rollback that takes a while"
            events.rollbackDelay = Duration.ofMillis(300)
            def rollingBack = new CountDownLatch(1)
            events.rollingBack = rollingBack
            def closed = new CountDownLatch(1)
            events.closed = closed
            Flux<Object> failing = Flux.from(transactionOperations.withTransaction(new DefaultTransactionDefinition()) { status ->
                Mono.error(new IllegalStateException("failed"))
            })
            Flux<Object> transaction = reused
                    ? connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer -> failing)
                    : failing

        when: "the transaction is cancelled while it is rolled back"
            def subscription = transaction.subscribe(value -> {}, error -> {})
            assert rollingBack.await(10, TimeUnit.SECONDS)
            subscription.dispose()

        then: "the connection is closed once the rollback completed, and nothing is committed"
            closed.await(10, TimeUnit.SECONDS)
            events.order == ["begin", "rollback", "rolled back", "onComplete", "close"]
            transactionOperations.transactionClaims.isEmpty()

        where:
            reused << [false, true]
    }

    void "a transaction on a connection of an outer scope that completes before the cancel isn't completed again"() {
        when:
            // The value of a Mono transaction is emitted after the commit: take(1) cancels a completed transaction
            def result = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, outer ->
                    Flux.from(transactionOperations.withTransactionMono(new DefaultTransactionDefinition(), status ->
                        insert(status.connection, 2).thenReturn("done")
                    )).take(1)
            ).blockLast()

        then:
            result == "done"
            events.transaction == ["onComplete"]
            transactionOperations.listenerConnectionStatuses.isEmpty()
            countRows() == 1
    }

    private long countRows() {
        return connectionOperations.withConnectionMono(ConnectionDefinition.REQUIRES_NEW, status ->
                Flux.from(status.connection.createStatement("SELECT COUNT(*) FROM lifecycle_note").execute())
                        .flatMap(result -> result.map((row, metadata) -> (row.get(0) as Number).longValue()))
                        .next()
        ).block()
    }

    private static Mono<Long> insert(Connection connection, int id) {
        return Flux.from(connection.createStatement("INSERT INTO lifecycle_note (id) VALUES ($id)").execute())
                .flatMap(result -> result.getRowsUpdated())
                .reduce(0L, (a, b) -> a + b)
    }

    private void execute(String sql) {
        connectionOperations.withConnectionMono(ConnectionDefinition.DEFAULT, status ->
                Flux.from(status.connection.createStatement(sql).execute())
                        .flatMap(result -> result.getRowsUpdated())
                        .then()
        ).block()
    }
}

@Requires(property = "transaction-listener-lifecycle-spec")
@Singleton
class LifecycleEvents {
    final List<String> connection = new CopyOnWriteArrayList<>()
    final List<String> transaction = new CopyOnWriteArrayList<>()
    // The begin, commit, rollback and close of the transactions, and the completion of their synchronizations, in order
    final List<String> order = new CopyOnWriteArrayList<>()
    volatile Duration completeDelay
    volatile Duration rollbackDelay
    volatile Duration commitDelay
    volatile CountDownLatch rollingBack
    volatile CountDownLatch closed

    void clear() {
        connection.clear()
        transaction.clear()
        order.clear()
        rollingBack = null
        closed = null
    }
}

/**
 * Records the begin, commit, rollback and close of the R2DBC connections, and delays the rollback.
 */
@Requires(property = "transaction-listener-lifecycle-spec")
@Singleton
class LifecycleConnectionRecorder implements BeanCreatedEventListener<ConnectionFactory> {

    private final LifecycleEvents events

    LifecycleConnectionRecorder(LifecycleEvents events) {
        this.events = events
    }

    @Override
    ConnectionFactory onCreated(BeanCreatedEvent<ConnectionFactory> event) {
        ConnectionFactory factory = event.bean
        return proxy(ConnectionFactory, factory) { Method method, Object[] args, Closure<Object> invoke ->
            Object result = invoke()
            return method.name == "create" ? Mono.from(result as Publisher<Connection>).map(this::recording) : result
        }
    }

    private Connection recording(Connection connection) {
        return proxy(Connection, connection) { Method method, Object[] args, Closure<Object> invoke ->
            switch (method.name) {
                case "beginTransaction":
                    return Mono.from(invoke() as Publisher<Void>).doOnSubscribe { events.order << "begin" }
                case "commitTransaction":
                    Duration commitDelay = events.commitDelay
                    Mono<Void> commit = Mono.from(invoke() as Publisher<Void>).doOnSubscribe { events.order << "commit" }
                    return commitDelay == null ? commit : Mono.delay(commitDelay).then(commit)
                case "rollbackTransaction":
                    Duration delay = events.rollbackDelay
                    Mono<Void> rollback = Mono.defer {
                        events.order << "rollback"
                        events.rollingBack?.countDown()
                        Mono<Void> result = Mono.from(invoke() as Publisher<Void>)
                        return (delay == null ? result : Mono.delay(delay).then(result)).doOnSuccess { events.order << "rolled back" }
                    }
                    return rollback
                case "close":
                    return Mono.from(invoke() as Publisher<Void>).doOnSuccess {
                        events.order << "close"
                        events.closed?.countDown()
                    }
                default:
                    return invoke()
            }
        }
    }

    private static <T> T proxy(Class<T> type, T delegate, Closure<Object> handler) {
        return (T) Proxy.newProxyInstance(LifecycleConnectionRecorder.classLoader, [type] as Class[], { Object proxy, Method method, Object[] args ->
            Closure<Object> invoke = {
                try {
                    return method.invoke(delegate, args)
                } catch (InvocationTargetException e) {
                    throw e.cause
                }
            }
            return handler.call(method, args, invoke)
        } as InvocationHandler)
    }
}

/**
 * A listener whose synchronizations follow the lifecycle of the connection.
 */
@Requires(property = "transaction-listener-lifecycle-spec")
@Singleton
class ConnectionLifecycleListener implements ReactiveTransactionExecutionListener<Connection> {

    private final LifecycleEvents events

    ConnectionLifecycleListener(LifecycleEvents events) {
        this.events = events
    }

    @Override
    Publisher<Void> beforeBegin(ConnectionStatus<Connection> status, TransactionDefinition definition) {
        ((ReactiveConnectionStatus<Connection>) status).registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            Publisher<Void> onComplete() {
                return Mono.fromRunnable { events.connection << "onComplete" }
            }

            @Override
            Publisher<Void> onError(Throwable throwable) {
                return Mono.fromRunnable { events.connection << ("onError " + throwable.message) }
            }

            @Override
            Publisher<Void> onClose() {
                return Mono.fromRunnable { events.connection << "onClose" }
            }

            @Override
            Publisher<Void> afterClose() {
                return Mono.fromRunnable { events.connection << "afterClose" }
            }
        })
        return Mono.empty()
    }
}

/**
 * A listener whose synchronizations belong to the transaction.
 */
@Requires(property = "transaction-listener-lifecycle-spec")
@Singleton
class TransactionBoundLifecycleListener implements ReactiveTransactionExecutionListener<Connection>, TransactionBoundExecutionListener {

    private final LifecycleEvents events

    TransactionBoundLifecycleListener(LifecycleEvents events) {
        this.events = events
    }

    @Override
    Publisher<Void> beforeBegin(ConnectionStatus<Connection> status, TransactionDefinition definition) {
        // Read when the transaction begins
        Duration delay = events.completeDelay
        ((ReactiveConnectionStatus<Connection>) status).registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            Publisher<Void> onComplete() {
                Mono<Void> complete = Mono.fromRunnable {
                    events.transaction << "onComplete"
                    events.order << "onComplete"
                }
                return delay == null ? complete : Mono.delay(delay).then(complete)
            }
        })
        return Mono.empty()
    }
}
