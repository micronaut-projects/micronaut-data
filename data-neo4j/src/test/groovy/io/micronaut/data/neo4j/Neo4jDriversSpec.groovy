package io.micronaut.data.neo4j

import io.micronaut.context.ApplicationContext
import io.micronaut.context.exceptions.BeanInstantiationException
import io.micronaut.context.exceptions.ConfigurationException
import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.neo4j.features.BookmarkRecorder
import io.micronaut.data.neo4j.features.OtherDriverTagRepository
import io.micronaut.data.neo4j.features.ReactiveTagRepository
import io.micronaut.data.neo4j.features.Tag
import io.micronaut.data.neo4j.features.TagRepository
import io.micronaut.data.neo4j.features.TagService
import io.micronaut.data.neo4j.operations.Neo4jReactorRepositoryOperations
import io.micronaut.data.neo4j.operations.Neo4jRepositoryOperations
import io.micronaut.data.neo4j.session.Neo4jConnectionOperations
import io.micronaut.data.neo4j.session.Neo4jDriverRegistration
import io.micronaut.data.neo4j.session.Neo4jGraphConfiguration
import io.micronaut.data.neo4j.session.Neo4jSessionConfigurer
import io.micronaut.data.neo4j.transaction.Neo4jReactorTransactionOperations
import io.micronaut.data.neo4j.transaction.Neo4jTransactionOperations
import io.micronaut.data.runtime.multitenancy.SchemaTenantResolver
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.transaction.TransactionDefinition
import org.neo4j.driver.AccessMode
import spock.lang.Specification

import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Checks repositories on several drivers, bookmarks shared by the sessions of a driver and a database per tenant.
 */
class Neo4jDriversSpec extends Specification {

    void "a repository uses the driver it names"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.drivers.other.uri': EmbeddedNeo4j.boltUri()])
        def tags = context.getBean(TagRepository)
        def otherTags = context.getBean(OtherDriverTagRepository)
        tags.deleteAll()

        when: "a node is saved through the other driver, which connects to the same server"
        def saved = otherTags.save(new Tag("drivers"))

        then: "it is read through either driver"
        otherTags.findByName("drivers").get().id == saved.id
        tags.findById(saved.id).get().name == "drivers"

        cleanup:
        tags?.deleteAll()
        context?.close()
    }

    void "beans injected without a name use the default driver when another driver is configured"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.drivers.other.uri': EmbeddedNeo4j.boltUri()])
        def tags = context.getBean(TagRepository)
        tags.deleteAll()

        expect: "each driver has its own beans, and the unqualified ones are those of the default driver"
        context.getBeansOfType(Neo4jRepositoryOperations).size() == 2
        context.getBean(Neo4jRepositoryOperations).is(context.getBean(Neo4jRepositoryOperations, Qualifiers.byName("default")))
        context.getBean(Neo4jReactorRepositoryOperations).is(context.getBean(Neo4jReactorRepositoryOperations, Qualifiers.byName("default")))
        context.getBean(Neo4jConnectionOperations).is(context.getBean(Neo4jConnectionOperations, Qualifiers.byName("default")))
        context.getBean(Neo4jTransactionOperations).is(context.getBean(Neo4jTransactionOperations, Qualifiers.byName("default")))
        context.getBean(Neo4jReactorTransactionOperations).is(context.getBean(Neo4jReactorTransactionOperations, Qualifiers.byName("default")))

        when: "a plain @Transactional method fails"
        context.getBean(TagService).saveAndFail("rolled back")

        then: "its transaction on the default driver is rolled back"
        thrown(IllegalStateException)
        tags.count() == 0

        cleanup:
        context?.close()
    }

    void "a configured driver needs both a username and a password"() {
        when:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.drivers.other.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.drivers.other.username': 'neo4j'])
        context.getBean(OtherDriverTagRepository).count()

        then:
        def e = thrown(BeanInstantiationException)
        rootCause(e) instanceof ConfigurationException
        rootCause(e).message == 'Neo4j driver [other] needs both micronaut.data.neo4j.drivers.other.username and micronaut.data.neo4j.drivers.other.password, or neither for a server without authentication'

        cleanup:
        context?.close()
    }

    void "a configured driver cannot be named default"() {
        when:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.drivers.default.uri': EmbeddedNeo4j.boltUri()])
        context.getBean(TagRepository).count()

        then:
        def e = thrown(BeanInstantiationException)
        rootCause(e) instanceof ConfigurationException
        rootCause(e).message.startsWith('The Neo4j driver name [default] is reserved for the driver of micronaut-neo4j')

        cleanup:
        context?.close()
    }

    void "a configured driver binds pool, timeout, encryption and bearer token settings"() {
        given:
        def context = ApplicationContext.run([
            'neo4j.uri'                                                       : EmbeddedNeo4j.boltUri(),
            'micronaut.data.neo4j.drivers.pooled.uri'                         : EmbeddedNeo4j.boltUri(),
            'micronaut.data.neo4j.drivers.pooled.bearer-token'                : 'secret-token',
            'micronaut.data.neo4j.drivers.pooled.max-connection-pool-size'    : 12,
            'micronaut.data.neo4j.drivers.pooled.connection-timeout'          : '5s',
            'micronaut.data.neo4j.drivers.pooled.connection-acquisition-timeout': '10s',
            'micronaut.data.neo4j.drivers.pooled.max-transaction-retry-time'  : '15s',
            'micronaut.data.neo4j.drivers.pooled.encrypted'                   : false
        ])

        expect:
        context.getBean(Neo4jDriverRegistration, Qualifiers.byName("pooled")).driver() != null

        cleanup:
        context?.close()
    }

    private static Throwable rootCause(Throwable e) {
        while (e.cause != null && e.cause != e) {
            e = e.cause
        }
        return e
    }

    void "the configuration binds the databases, bookmarks and index creation"() {
        given:
        def context = ApplicationContext.run([
            'neo4j.uri'                                  : EmbeddedNeo4j.boltUri(),
            'micronaut.data.neo4j.drivers.other.uri'     : EmbeddedNeo4j.boltUri(),
            'micronaut.data.neo4j.database'              : 'neo4j',
            'micronaut.data.neo4j.databases.other'       : 'system',
            'micronaut.data.neo4j.bookmarks'             : false,
            'micronaut.data.neo4j.create-indexes'        : true
        ])
        def configuration = context.getBean(Neo4jGraphConfiguration)

        expect:
        configuration.databaseOf('default') == 'neo4j'
        configuration.databaseOf('other') == 'system'
        configuration.databaseOf('unknown') == null
        !configuration.bookmarks
        configuration.createIndexes
        context.getBean(Neo4jSessionConfigurer, Qualifiers.byName("default")).sessionConfig().database().get() == 'neo4j'
        context.getBean(Neo4jSessionConfigurer, Qualifiers.byName("other")).sessionConfig().database().get() == 'system'

        cleanup:
        context?.close()
    }

    void "sessions of a driver share a bookmark manager unless disabled"() {
        given:
        def enabled = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri()])
        def disabled = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.bookmarks': false])

        expect:
        enabled.getBean(Neo4jSessionConfigurer, Qualifiers.byName("default")).sessionConfig().bookmarkManager().present
        !disabled.getBean(Neo4jSessionConfigurer, Qualifiers.byName("default")).sessionConfig().bookmarkManager().present

        cleanup:
        enabled?.close()
        disabled?.close()
    }

    void "sessions on other threads and in transactions begin with the bookmarks of the writes before them"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'spec.name': 'Neo4jDriversSpec'])
        def recorder = context.getBean(BookmarkRecorder)
        def tags = context.getBean(TagRepository)
        def service = context.getBean(TagService)
        def executor = Executors.newSingleThreadExecutor()
        def otherThread = executor.submit({ Thread.currentThread().name } as Callable<String>).get()
        tags.deleteAll()

        when: "a node is written on this thread and read on another"
        recorder.reset()
        def saved = tags.save(new Tag("causal"))
        def written = recorder.received.last()
        recorder.reset()
        def found = executor.submit({ tags.findById(saved.id) } as Callable<Optional<Tag>>).get()

        then: "the session of the other thread shares the bookmark manager, which hands its transaction the bookmark of the write"
        !written.isEmpty()
        recorder.sessions*.thread() == [otherThread]
        recorder.sessions[0].bookmarkManager().is(recorder.manager)
        !recorder.handedOut.isEmpty()
        recorder.handedOut.every { it.containsAll(written) }
        found.get().name == "causal"

        when: "a node is written on the other thread and changed in a transaction on this thread"
        recorder.reset()
        def other = executor.submit({ tags.save(new Tag("other")) } as Callable<Tag>).get()
        def writtenElsewhere = recorder.received.last()
        recorder.reset()
        def renamed = service.renameAndFind(other.id, "renamed")
        def committed = recorder.received.last()

        then: "the transaction runs in one session that begins with the bookmark of the other thread's write"
        renamed.get() == "renamed"
        recorder.sessions*.thread() == [Thread.currentThread().name]
        recorder.sessions[0].bookmarkManager().is(recorder.manager)
        !recorder.handedOut.isEmpty()
        recorder.handedOut.every { it.containsAll(writtenElsewhere) }
        recorder.received.size() == 1
        committed != writtenElsewhere

        when: "the other thread reads after the transaction commits"
        recorder.reset()
        def readElsewhere = executor.submit({ tags.findById(other.id) } as Callable<Optional<Tag>>).get()

        then: "its session begins with the bookmark of the transaction"
        recorder.handedOut.every { it.containsAll(committed) }
        !recorder.handedOut.isEmpty()
        readElsewhere.get().name == "renamed"

        cleanup:
        executor?.shutdownNow()
        context?.close()
    }

    void "sessions use the database of the current tenant"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.database': 'neo4j'])
        def tenant = 'neo4j'
        context.registerSingleton(SchemaTenantResolver, { tenant } as SchemaTenantResolver)
        def tags = context.getBean(TagRepository)

        when:
        tags.count()

        then:
        noExceptionThrown()

        when: "the tenant's database does not exist"
        tenant = 'tenant-without-a-database'
        tags.count()

        then:
        def e = thrown(DataAccessException)
        e.message.toLowerCase().contains('tenant-without-a-database')

        cleanup:
        context?.close()
    }

    void "each tenant database has a bookmark manager of its own"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.database': 'neo4j'])
        String tenant = null
        context.registerSingleton(SchemaTenantResolver, { tenant } as SchemaTenantResolver)
        def driver = context.getBean(Neo4jDriverRegistration, Qualifiers.byName("default")).driver()
        def sessions = context.getBean(Neo4jSessionConfigurer, Qualifiers.byName("default"))

        when: "sessions are configured without a tenant, for the configured database and for two tenant databases"
        def configured = sessions.sessionConfig().bookmarkManager().get()
        tenant = 'neo4j'
        def configuredTenant = sessions.sessionConfig().bookmarkManager().get()
        tenant = 'acme'
        def acme = sessions.sessionConfig().bookmarkManager().get()
        def acmeAgain = sessions.sessionConfig().bookmarkManager().get()
        tenant = 'globex'
        def globex = sessions.sessionConfig().bookmarkManager().get()

        then: "the configured database keeps the manager of the driver, and each tenant database gets one of its own"
        configured.is(driver.executableQueryBookmarkManager())
        configuredTenant.is(configured)
        acme.is(acmeAgain)
        !acme.is(configured)
        !globex.is(acme)
        !globex.is(configured)

        cleanup:
        context?.close()
    }

    void "sessions of read-only connections use the read access mode"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri()])
        def sessions = context.getBean(Neo4jSessionConfigurer, Qualifiers.byName("default"))

        expect:
        sessions.sessionConfig().defaultAccessMode() == AccessMode.WRITE
        sessions.sessionConfig(ConnectionDefinition.DEFAULT).defaultAccessMode() == AccessMode.WRITE
        sessions.sessionConfig(ConnectionDefinition.READ_ONLY).defaultAccessMode() == AccessMode.READ
        sessions.configuredDatabaseSessionConfig().defaultAccessMode() == AccessMode.WRITE

        cleanup:
        context?.close()
    }

    void "reads and read-only transactions open their sessions in read access mode"() {
        given:
        def context = ApplicationContext.run(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'spec.name': 'Neo4jDriversSpec'])
        def recorder = context.getBean(BookmarkRecorder)
        def tags = context.getBean(TagRepository)
        def reactiveTags = context.getBean(ReactiveTagRepository)
        def transactions = context.getBean(Neo4jTransactionOperations)
        def reactiveTransactions = context.getBean(Neo4jReactorTransactionOperations)
        tags.deleteAll()

        when: "a node is written, then read without a transaction"
        recorder.reset()
        def saved = tags.save(new Tag("routed"))
        def writeModes = recorder.sessions*.accessMode()
        recorder.reset()
        def found = tags.findById(saved.id)
        def reactiveFound = reactiveTags.findById(saved.id).blockOptional()
        def readQueryCount = context.getBean(Neo4jRepositoryOperations).executeReadQuery("MATCH (t:Tag) RETURN count(t)", [:], Long)
        def reactiveReadQueryCount = context.getBean(Neo4jReactorRepositoryOperations).executeReadQuery("MATCH (t:Tag) RETURN count(t)", [:], Long).collectList().block()

        then:
        writeModes == [AccessMode.WRITE]
        recorder.sessions*.accessMode() == [AccessMode.READ, AccessMode.READ, AccessMode.READ, AccessMode.READ]
        found.present
        reactiveFound.present
        readQueryCount == [1L]
        reactiveReadQueryCount == [1L]

        when: "it is read in a read-only transaction and in a reactive read-only transaction"
        recorder.reset()
        def count = transactions.executeRead { status -> tags.count() }
        def reactiveCount = reactiveTransactions.withTransactionMono(TransactionDefinition.READ_ONLY, status -> reactiveTags.count()).block()

        then:
        count == 1
        reactiveCount == 1
        recorder.sessions*.accessMode() == [AccessMode.READ, AccessMode.READ]

        when: "a read-write transaction reads"
        recorder.reset()
        transactions.executeWrite { status -> tags.count() }

        then:
        recorder.sessions*.accessMode() == [AccessMode.WRITE]

        cleanup:
        tags?.deleteAll()
        context?.close()
    }

    void "indexes are created at startup in the configured database when the tenant comes from a request"() {
        given: "a tenant resolver that fails outside a request, like the HTTP header resolver"
        SchemaTenantResolver outsideRequest = { throw new IllegalStateException("No tenant outside a request") } as SchemaTenantResolver
        def context = ApplicationContext.builder()
            .properties(['neo4j.uri': EmbeddedNeo4j.boltUri(), 'micronaut.data.neo4j.create-indexes': true])
            .singletons(outsideRequest)
            .start()
        def driver = context.getBean(Neo4jDriverRegistration, Qualifiers.byName("default")).driver()

        when:
        def constraints = driver.executableQuery("SHOW CONSTRAINTS YIELD name RETURN name").execute().records()*.get("name")*.asString()

        then: "the context started and the constraints exist"
        constraints.contains('Account_email_unique')

        when: "a repository runs outside a request"
        context.getBean(TagRepository).count()

        then: "it still needs a tenant"
        def e = thrown(RuntimeException)
        rootCause(e).message == 'No tenant outside a request'

        cleanup:
        context?.close()
    }
}
