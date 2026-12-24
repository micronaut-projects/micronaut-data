package io.micronaut.data.neo4j.transaction

import io.micronaut.context.ApplicationContext
import io.micronaut.data.neo4j.EmbeddedNeo4j
import io.micronaut.data.neo4j.features.AsyncTagService
import io.micronaut.data.neo4j.features.BookmarkRecorder
import io.micronaut.data.neo4j.features.Tag
import io.micronaut.data.neo4j.features.TagRepository
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.transaction.async.AsyncTransactionOperations
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.CompletionException

/**
 * Verifies {@code @Transactional} on methods that return a {@link java.util.concurrent.CompletionStage}.
 */
class Neo4jAsyncTransactionSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run([
        'neo4j.uri'                             : EmbeddedNeo4j.boltUri(),
        'micronaut.data.neo4j.drivers.other.uri': EmbeddedNeo4j.boltUri(),
        'spec.name'                             : 'Neo4jDriversSpec'
    ])

    TagRepository tags = context.getBean(TagRepository)
    AsyncTagService service = context.getBean(AsyncTagService)

    void setup() {
        tags.deleteAll()
    }

    void cleanup() {
        tags.deleteAll()
    }

    void "each driver has asynchronous transaction operations, and those of the default driver are the primary ones"() {
        expect:
        context.getBeansOfType(AsyncTransactionOperations).size() == 2
        context.getBean(AsyncTransactionOperations).is(context.getBean(AsyncTransactionOperations, Qualifiers.byName("default")))
        !context.getBean(AsyncTransactionOperations).is(context.getBean(AsyncTransactionOperations, Qualifiers.byName("other")))
    }

    void "an asynchronous method commits its writes in one transaction"() {
        given:
        def recorder = context.getBean(BookmarkRecorder)
        recorder.reset()

        when:
        def count = service.saveBothAndCount("first", "second").toCompletableFuture().join()

        then: "the writes and the read share one session, and are committed when the stage has completed"
        count == 2
        recorder.sessions.size() == 1
        tags.count() == 2
    }

    void "an asynchronous method that fails rolls back all its writes"() {
        when:
        service.saveBothAndFail("first", "second").toCompletableFuture().join()

        then:
        def e = thrown(CompletionException)
        rootCause(e) instanceof IllegalStateException
        rootCause(e).message == "Rolled back"
        tags.count() == 0
    }

    void "the transaction of an asynchronous method covers the calls of a reactive repository"() {
        when:
        service.saveWithBothRepositoriesAndFail("first", "second").toCompletableFuture().join()

        then:
        def e = thrown(CompletionException)
        rootCause(e).message == "Rolled back"
        tags.count() == 0
    }

    void "the transaction of an asynchronous method covers each operation that saving several entities takes"() {
        given: "a tag to create and one to update, which are saved one after the other"
        def existing = tags.save(new Tag("existing"))
        def changed = new Tag("changed")
        changed.id = existing.id

        when:
        service.saveAllAndFail([new Tag("created"), changed]).toCompletableFuture().join()

        then:
        def e = thrown(CompletionException)
        rootCause(e).message == "Rolled back"
        tags.findAll()*.name == ["existing"]
    }

    void "an asynchronous method uses the driver that its transaction names"() {
        when:
        def count = service.saveBothAndCountOnOther("first", "second").toCompletableFuture().join()

        then:
        count == 2
        tags.count() == 2

        when:
        service.saveBothAndFailOnOther("third", "fourth").toCompletableFuture().join()

        then:
        def e = thrown(CompletionException)
        rootCause(e).message == "Rolled back"
        tags.count() == 2
    }

    private static Throwable rootCause(Throwable e) {
        while (e.cause != null && e.cause != e) {
            e = e.cause
        }
        return e
    }
}
