package io.micronaut.data.oracle.graph.r2dbc

import io.micronaut.context.BeanContext
import io.micronaut.core.annotation.NonBlocking
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.graph.annotation.GraphRepository
import io.micronaut.data.oracle.graph.r2dbc.wallet.Memo
import io.micronaut.data.oracle.graph.r2dbc.wallet.MemoGraph
import io.micronaut.data.oracle.graph.r2dbc.wallet.Vault
import io.micronaut.data.oracle.graph.r2dbc.wallet.VaultGraph
import io.micronaut.data.oracle.graph.r2dbc.wallet.Wallet
import io.micronaut.data.oracle.graph.r2dbc.wallet.WalletGraph
import io.micronaut.data.oracle.graph.r2dbc.wallet.WalletService
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Inject
import reactor.core.publisher.Flux
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Unroll

import java.sql.Timestamp
import java.time.LocalDateTime

/**
 * Queries and writes a property graph with a reactive repository on the Oracle R2DBC driver.
 */
@MicronautTest(transactional = false)
class OracleGraphR2dbcSpec extends Specification {

    @Inject
    BeanContext beanContext

    @Inject
    WalletGraph walletGraph

    @Inject
    VaultGraph vaultGraph

    @Inject
    MemoGraph memoGraph

    @Inject
    WalletService walletService

    @Inject
    ConnectionFactory connectionFactory

    @Shared
    boolean created

    void setup() {
        if (!created) {
            sql("DROP PROPERTY GRAPH IF EXISTS wallet_graph",
                "DROP TABLE IF EXISTS payments",
                "DROP TABLE IF EXISTS wallets",
                "CREATE TABLE wallets (id NUMBER PRIMARY KEY, owner VARCHAR2(100), opened TIMESTAMP, audited TIMESTAMP)",
                "CREATE TABLE payments (id NUMBER PRIMARY KEY, src NUMBER REFERENCES wallets (id), dst NUMBER REFERENCES wallets (id), amount NUMBER(10, 2))",
                """CREATE PROPERTY GRAPH wallet_graph
                   VERTEX TABLES (wallets KEY (id) LABEL Wallet PROPERTIES (id, owner, opened, audited))
                   EDGE TABLES (payments KEY (id)
                       SOURCE KEY (src) REFERENCES wallets (id)
                       DESTINATION KEY (dst) REFERENCES wallets (id)
                       LABEL PAID PROPERTIES (id, amount))""",
                "DROP PROPERTY GRAPH IF EXISTS vault_graph",
                "DROP TABLE IF EXISTS vaults",
                "CREATE TABLE vaults (id NUMBER PRIMARY KEY, name VARCHAR2(100))",
                "CREATE PROPERTY GRAPH vault_graph VERTEX TABLES (vaults KEY (id) LABEL Vault PROPERTIES (id, name))",
                "DROP PROPERTY GRAPH IF EXISTS memo_graph",
                "DROP TABLE IF EXISTS memos",
                "CREATE TABLE memos (id NUMBER PRIMARY KEY, title VARCHAR2(100), body CLOB, attachment BLOB)",
                "CREATE PROPERTY GRAPH memo_graph VERTEX TABLES (memos KEY (id) LABEL Memo PROPERTIES (id, title, body, attachment))")
            created = true
        }
        sql("DELETE FROM memos")
        sql("DELETE FROM vaults", "INSERT INTO vaults VALUES (1, 'Main')",
            "DELETE FROM payments", "DELETE FROM wallets",
            "INSERT INTO wallets VALUES (1, 'Alice', TIMESTAMP '2024-01-15 09:30:00', TIMESTAMP '2024-02-01 12:00:00')",
            "INSERT INTO wallets VALUES (2, 'Bob', NULL, NULL)",
            "INSERT INTO wallets VALUES (3, 'Carol', NULL, NULL)",
            "INSERT INTO payments VALUES (1, 1, 2, 500)",
            "INSERT INTO payments VALUES (2, 2, 3, 1500)")
    }

    void "graph queries stream over R2DBC"() {
        expect:
        walletGraph.findByOwnerStartsWithOrderByOwner("").map { it.owner() }.collectList().block() == ["Alice", "Bob", "Carol"]
        walletGraph.findByPaymentsAmountGreaterThan(1000).map { it.owner() }.collectList().block() == ["Bob"]
        walletGraph.findByPaymentsToOwner("Carol").map { it.owner() }.collectList().block() == ["Bob"]
        walletGraph.existsPathByPayments(1L, 3L).block()
        !walletGraph.existsPathByPayments(3L, 1L).block()
        walletGraph.findById(2L).block().owner() == "Bob"
    }

    void "paths are read over R2DBC, shortest first"() {
        given:
        sql("INSERT INTO payments VALUES (3, 1, 3, 50)")

        when:
        def paths = walletGraph.findAllPathsByPayments(1L, 3L).collectList().block()

        then:
        walletGraph.countPathsByPayments(1L, 3L).block() == 2
        paths.collect { it.nodes()*.owner() } == [["Alice", "Carol"], ["Alice", "Bob", "Carol"]]
        paths[1].relationships()*.type() == ["PAID", "PAID"]
        paths[1].relationships()*.id()*.longValue() == [1L, 2L]
        paths[1].relationships()*.properties()*.amount*.longValue() == [500L, 1500L]

        and: "no path is an empty list"
        walletGraph.findAllPathsByPayments(3L, 1L).collectList().block() == []
    }

    void "temporal columns read as they do over JDBC"() {
        when:
        def alice = walletGraph.findById(1L).block()

        then: "a TIMESTAMP reads as a LocalDateTime and as an Instant"
        alice.opened() == LocalDateTime.of(2024, 1, 15, 9, 30)
        alice.audited() == Timestamp.valueOf(LocalDateTime.of(2024, 2, 1, 12, 0)).toInstant()
        walletGraph.findById(2L).block().opened() == null
    }

    void "a null argument is bound as an untyped null"() {
        expect: "comparing a NUMBER with a null matches nothing rather than failing with ORA-00932"
        walletGraph.findByPaymentsAmountGreaterThan(null).collectList().block() == []
    }

    void "asynchronous methods run on the reactive operations"() {
        expect:
        walletGraph.countByOwnerStartsWith("").get() == 3L
        walletGraph.countByOwnerStartsWith("A").get() == 1L
    }

    void "nodes are written to their vertex table through R2DBC"() {
        when:
        walletGraph.save(new Wallet(4L, "Dave", [])).block()

        then:
        walletGraph.findById(4L).block().owner() == "Dave"

        when:
        walletGraph.update(new Wallet(4L, "Dave Smith", [])).block()

        then:
        walletGraph.findById(4L).block().owner() == "Dave Smith"

        when:
        walletGraph.deleteById(4L).block()

        then:
        walletGraph.findById(4L).block() == null
    }

    void "insert returning runs as SQL through R2DBC"() {
        when:
        def inserted = walletGraph.insertReturning(new Wallet(7L, "Grace", [])).block()

        then:
        inserted.owner() == "Grace"
        walletGraph.findById(7L).block().owner() == "Grace"
    }

    void "update returning runs as SQL through R2DBC"() {
        when:
        def updated = walletGraph.updateReturning(new Wallet(2L, "Bob Smith", [])).block()

        then:
        updated.owner() == "Bob Smith"
        walletGraph.findById(2L).block().owner() == "Bob Smith"
    }

    void "update returning a property runs as SQL through R2DBC"() {
        expect:
        walletGraph.updateReturningOwner(new Wallet(2L, "Bob Jones", [])).block() == "Bob Jones"
        walletGraph.updateReturningOwner(2L, "Bob Brown").block() == "Bob Brown"
        walletGraph.findById(2L).block().owner() == "Bob Brown"

        and: "a collection of identifiers is not checked as a collection of nodes"
        walletGraph.updateByIdInReturningOwner([2L], "Bob Wu").block() == "Bob Wu"
        walletGraph.findById(2L).block().owner() == "Bob Wu"
    }

    void "large objects are read in full while the row is open"() {
        given:
        memoGraph.save(new Memo(1L, "Minutes", "x" * 5000, [1, 2, 3] as byte[])).block()

        when:
        def memo = memoGraph.findById(1L).block()

        then:
        memo.body() == "x" * 5000
        memo.attachment() == [1, 2, 3] as byte[]
    }

    void "the columns of the rows, rather than the text of the query, tell path steps apart"() {
        given:
        memoGraph.save(new Memo(1L, "Minutes", "Notes", [7] as byte[])).block()

        expect:
        memoGraph.findAllNotMarked().map { it.title() }.collectList().block() == ["Minutes"]
    }

    void "delete returning runs as SQL through R2DBC"() {
        given:
        walletGraph.save(new Wallet(7L, "Grace", [])).block()
        walletGraph.save(new Wallet(8L, "Heidi", [])).block()

        when:
        def deleted = walletGraph.deleteReturning(new Wallet(7L, "Grace", [])).block()

        then:
        deleted.owner() == "Grace"
        walletGraph.findById(7L).block() == null

        expect:
        walletGraph.deleteReturningOwner(new Wallet(8L, "Heidi", [])).block() == "Heidi"
        walletGraph.findById(8L).block() == null
    }

    void "delete returning a batch runs as SQL through R2DBC"() {
        given:
        walletGraph.save(new Wallet(8L, "Heidi", [])).block()
        walletGraph.save(new Wallet(9L, "Ivan", [])).block()

        when:
        def batch = walletGraph.deleteReturning([new Wallet(8L, "Heidi", []), new Wallet(9L, "Ivan", [])]).collectList().block()

        then:
        batch*.owner() == ["Heidi", "Ivan"]
        walletGraph.findById(8L).block() == null
        walletGraph.findById(9L).block() == null
    }

    @Unroll
    void "a reactive write of a node with a single relationship set fails rather than losing the edge: #description"() {
        given:
        def main = new Vault(1L, "Main", null)

        when: "nothing runs until it is subscribed to"
        def publisher = write.call(vaultGraph, new Vault(2L, "Spare", main))

        then:
        notThrown(DataAccessException)

        when:
        Flux.from(publisher).blockLast()

        then:
        def e = thrown(DataAccessException)
        e.message.contains("relationship [backup]")
        e.message.contains("edge table")

        and: "no row was written"
        vaultGraph.count().block() == 1
        vaultGraph.findById(1L).block().name() == "Main"

        where:
        description           | write
        "save"                | { graph, vault -> graph.save(vault) }
        "saveAll"             | { graph, vault -> graph.saveAll([new Vault(3L, "Cold", null), vault]) }
        "update"              | { graph, vault -> graph.update(new Vault(1L, "Changed", vault)) }
        "updateAll"           | { graph, vault -> graph.updateAll([new Vault(1L, "Changed", vault)]) }
        "updateReturningName" | { graph, vault -> graph.updateReturningName(new Vault(1L, "Changed", vault)) }
    }

    void "the stereotype fails the build on blocking methods"() {
        expect:
        def definition = beanContext.getBeanDefinition(WalletGraph)
        definition.hasStereotype(GraphRepository)
        definition.hasStereotype(NonBlocking)
    }

    void "graph queries and writes share reactive transactions"() {
        expect:
        walletService.saveAndCount(new Wallet(5L, "Erin", [])).block() == 4

        when:
        walletService.saveAndFail(new Wallet(6L, "Frank", [])).block()

        then:
        thrown(IllegalStateException)
        walletGraph.findById(6L).block() == null
    }

    private void sql(String... statements) {
        Flux.usingWhen(connectionFactory.create(),
            (Connection connection) -> Flux.fromArray(statements).concatMap { statement ->
                Flux.from(connection.createStatement(statement).execute()).concatMap { result -> result.getRowsUpdated() }
            },
            (Connection connection) -> connection.close()
        ).blockLast()
    }
}
