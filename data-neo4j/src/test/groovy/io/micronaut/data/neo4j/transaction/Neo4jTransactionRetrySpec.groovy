package io.micronaut.data.neo4j.transaction

import io.micronaut.data.connection.ConnectionOperations
import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.connection.reactive.ReactiveConnectionStatus
import io.micronaut.data.neo4j.session.Neo4jConnection
import io.micronaut.data.neo4j.session.Neo4jGraphConfiguration
import io.micronaut.data.neo4j.session.Neo4jReactiveConnection
import io.micronaut.data.neo4j.session.Neo4jReactorConnectionOperations
import io.micronaut.transaction.TransactionDefinition
import org.neo4j.driver.Session
import org.neo4j.driver.Transaction
import org.neo4j.driver.TransactionConfig
import org.neo4j.driver.exceptions.TransientException
import org.neo4j.driver.reactivestreams.ReactiveSession
import org.neo4j.driver.reactivestreams.ReactiveTransaction
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies bounded retry of top-level Neo4j transactions on {@link TransientException}.
 */
class Neo4jTransactionRetrySpec extends Specification {

    void "blocking top-level transactions retry transient failures up to the configured limit"() {
        given:
        def config = new Neo4jGraphConfiguration(maxTransactionRetries: 2, transactionRetryDelay: Duration.ZERO)
        def session = Stub(Session) {
            beginTransaction(_ as TransactionConfig) >> {
                Stub(Transaction) {
                    isOpen() >> true
                }
            }
        }
        def connectionOperations = Stub(ConnectionOperations) {
            findConnectionStatus() >> Optional.empty()
            execute(_ as io.micronaut.data.connection.ConnectionDefinition, _ as java.util.function.Function) >> { args ->
                def status = Stub(ConnectionStatus) {
                    getConnection() >> new Neo4jConnection(session)
                }
                args[1].apply(status)
            }
        }
        def transactions = new DefaultNeo4jTransactionOperations(connectionOperations, null, config)
        def attempts = new AtomicInteger()

        when:
        def result = transactions.executeWrite {
            if (attempts.incrementAndGet() < 3) {
                throw new TransientException("Neo.TransientError.Transaction.DeadlockDetected", "deadlock")
            }
            "ok"
        }

        then:
        result == "ok"
        attempts.get() == 3

        when: "retries are exhausted"
        attempts.set(0)
        transactions.executeWrite {
            attempts.incrementAndGet()
            throw new TransientException("Neo.TransientError.Transaction.DeadlockDetected", "still locked")
        }

        then: "the transient exception is thrown after 1 initial attempt + 2 retries"
        thrown(TransientException)
        attempts.get() == 3
    }

    void "reactive top-level transactions retry transient failures without wrapping the exhausted error"() {
        given:
        def config = new Neo4jGraphConfiguration(maxTransactionRetries: 2, transactionRetryDelay: Duration.ofMillis(1))
        def session = Stub(ReactiveSession) {
            beginTransaction(_ as TransactionConfig) >> Mono.just(Stub(ReactiveTransaction) {
                commit() >> Mono.empty()
                rollback() >> Mono.empty()
            })
        }
        def connectionOperations = Stub(Neo4jReactorConnectionOperations) {
            withConnectionMono(_ as io.micronaut.data.connection.ConnectionDefinition, _ as java.util.function.Function) >> { args ->
                def status = Stub(ReactiveConnectionStatus) {
                    getConnection() >> new Neo4jReactiveConnection(session)
                }
                args[1].apply(status)
            }
            withConnectionFlux(_ as io.micronaut.data.connection.ConnectionDefinition, _ as java.util.function.Function) >> { args ->
                def status = Stub(ReactiveConnectionStatus) {
                    getConnection() >> new Neo4jReactiveConnection(session)
                }
                args[1].apply(status)
            }
        }
        def transactions = new DefaultNeo4jReactorTransactionOperations(connectionOperations, config)
        def monoAttempts = new AtomicInteger()
        def fluxAttempts = new AtomicInteger()

        when:
        def monoResult = transactions.withTransactionMono(TransactionDefinition.DEFAULT) {
            if (monoAttempts.incrementAndGet() < 3) {
                return Mono.error(new TransientException("Neo.TransientError.Transaction.DeadlockDetected", "deadlock"))
            }
            Mono.just("ok")
        }.block()

        then:
        monoResult == "ok"
        monoAttempts.get() == 3

        when:
        def fluxResult = Flux.from(transactions.withTransaction(TransactionDefinition.DEFAULT) {
            if (fluxAttempts.incrementAndGet() < 2) {
                return Flux.error(new TransientException("Neo.TransientError.Transaction.DeadlockDetected", "deadlock"))
            }
            Flux.just("a", "b")
        }).collectList().block()

        then:
        fluxResult == ["a", "b"]
        fluxAttempts.get() == 2

        when: "retries are exhausted"
        monoAttempts.set(0)
        transactions.withTransactionMono(TransactionDefinition.DEFAULT) {
            monoAttempts.incrementAndGet()
            Mono.error(new TransientException("Neo.TransientError.Transaction.DeadlockDetected", "still locked"))
        }.block()

        then:
        thrown(TransientException)
        monoAttempts.get() == 3
    }
}
