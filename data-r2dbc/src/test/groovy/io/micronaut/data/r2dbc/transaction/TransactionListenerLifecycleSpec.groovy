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
import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.connection.reactive.ReactiveConnectionStatus
import io.micronaut.data.connection.reactive.ReactiveConnectionSynchronization
import io.micronaut.data.r2dbc.connection.DefaultR2dbcReactorConnectionOperations
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.support.DefaultTransactionDefinition
import io.micronaut.transaction.support.ReactiveTransactionExecutionListener
import io.r2dbc.spi.Connection
import jakarta.inject.Singleton
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList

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

        then: "the transaction is committed, its synchronizations ran and it is no longer tracked"
            first == "first"
            eventually { events.transaction == ["onComplete"] }
            transactionOperations.listenerConnectionStatuses.isEmpty()
            countRows() == 1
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

    private static void eventually(Closure<Boolean> condition) {
        for (int i = 0; i < 50 && !condition.call(); i++) {
            Thread.sleep(100)
        }
        assert condition.call()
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

    void clear() {
        connection.clear()
        transaction.clear()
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
        ((ReactiveConnectionStatus<Connection>) status).registerReactiveSynchronization(new ReactiveConnectionSynchronization() {
            @Override
            Publisher<Void> onComplete() {
                return Mono.fromRunnable { events.transaction << "onComplete" }
            }
        })
        return Mono.empty()
    }
}
