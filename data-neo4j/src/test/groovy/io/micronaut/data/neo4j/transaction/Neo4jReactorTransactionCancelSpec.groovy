package io.micronaut.data.neo4j.transaction

import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.neo4j.session.Neo4jReactiveConnection
import io.micronaut.data.neo4j.session.Neo4jReactorConnectionOperations
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.support.AbstractReactorTransactionOperations
import org.neo4j.driver.reactivestreams.ReactiveSession
import org.neo4j.driver.reactivestreams.ReactiveTransaction
import reactor.core.publisher.Mono
import spock.lang.Specification

/**
 * Checks how the reactive transactions end when a subscriber cancels, without a server.
 */
class Neo4jReactorTransactionCancelSpec extends Specification {

    def operations = new DefaultNeo4jReactorTransactionOperations(Mock(Neo4jReactorConnectionOperations))
    def connection = new Neo4jReactiveConnection(Mock(ReactiveSession))
    def connectionStatus = Stub(ConnectionStatus) {
        getConnection() >> connection
    }
    def status = new AbstractReactorTransactionOperations.DefaultReactiveTransactionStatus(connectionStatus, true, TransactionDefinition.DEFAULT, operations)

    void "a rollback that fails on cancel completes the transaction without an error"() {
        given:
        def transaction = Mock(ReactiveTransaction)
        connection.setTransaction(transaction)

        when:
        Mono.from(operations.doCancel(status)).block()

        then:
        1 * transaction.rollback() >> Mono.error(new IllegalStateException("Connection lost"))
        noExceptionThrown()
        status.isCompleted()
        connection.getTransaction() == null
    }

    void "a cancel rolls back the transaction"() {
        given:
        def transaction = Mock(ReactiveTransaction)
        connection.setTransaction(transaction)

        when:
        Mono.from(operations.doCancel(status)).block()

        then:
        1 * transaction.rollback() >> Mono.empty()
        0 * transaction.commit()
        status.isCompleted()
    }

    void "the transaction stays on the connection until the commit or the rollback is subscribed to"() {
        given:
        def transaction = Mock(ReactiveTransaction)
        connection.setTransaction(transaction)

        when:
        def commit = operations.commitTransaction(connectionStatus, TransactionDefinition.DEFAULT)
        def rollback = operations.rollbackTransaction(connectionStatus, TransactionDefinition.DEFAULT)

        then:
        0 * transaction._
        connection.getTransaction().is(transaction)

        when:
        Mono.from(commit).block()
        Mono.from(rollback).block()

        then: "the commit takes the transaction, and the rollback finds none left"
        1 * transaction.commit() >> Mono.empty()
        0 * transaction.rollback()
        connection.getTransaction() == null
    }
}
