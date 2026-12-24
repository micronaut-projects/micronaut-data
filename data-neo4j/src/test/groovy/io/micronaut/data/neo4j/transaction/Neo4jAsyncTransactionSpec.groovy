package io.micronaut.data.neo4j.transaction

import io.micronaut.context.ApplicationContext
import io.micronaut.data.neo4j.EmbeddedNeo4j
import io.micronaut.data.neo4j.features.AsyncTagService
import io.micronaut.data.neo4j.features.BookmarkRecorder
import io.micronaut.data.neo4j.features.Tag
import io.micronaut.data.neo4j.features.TagRepository
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.transaction.async.AsyncTransactionOperations
import io.micronaut.transaction.exceptions.UnexpectedRollbackException
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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

    void "cancelling the future of an asynchronous method rolls its transaction back"() {
        given:
        def existing = tags.save(new Tag("existing"))
        def renamed = new Tag("renamed")
        renamed.id = existing.id
        def written = new CompletableFuture<Void>()
        def resume = new CompletableFuture<Void>()
        def done = new CompletableFuture<Object>()

        when: "the caller gives up while the method waits after two writes"
        def result = service.renameAndWait(renamed, "first", written, resume, "second", done).toCompletableFuture()
        written.get(30, TimeUnit.SECONDS)
        result.cancel(true)

        and: "another transaction writes the same node, which the cancelled one had locked"
        CompletableFuture.runAsync { tags.update(existing) }.get(30, TimeUnit.SECONDS)

        and: "the method goes on"
        resume.complete(null)
        done.get(30, TimeUnit.SECONDS)

        then: "nothing it writes becomes durable"
        result.cancelled
        tags.findAll()*.name == ["existing"]

        cleanup: "lets the method end if the test failed before, so that it holds no lock"
        resume?.complete(null)
    }

    void "a cancelled method that joined a transaction keeps it from being committed"() {
        when:
        service.cancelJoinedMethod("first").toCompletableFuture().get(30, TimeUnit.SECONDS)

        then:
        def e = thrown(ExecutionException)
        e.cause instanceof UnexpectedRollbackException
        tags.count() == 0
    }

    void "a method that moves to another executor takes the transaction there with the propagated context"() {
        given:
        def executor = Executors.newSingleThreadExecutor()

        when:
        service.saveBothOnExecutorAndFail("first", "second", executor).toCompletableFuture().join()

        then:
        def e = thrown(CompletionException)
        rootCause(e).message == "Rolled back"
        tags.count() == 0

        cleanup:
        executor.shutdownNow()
    }

    void "the transaction of a blocking method does not cover the calls of an asynchronous repository"() {
        when:
        service.saveInBlockingTransactionAndFail("first")

        then: "they run in a session of their own, which has committed"
        def e = thrown(IllegalStateException)
        e.message == "Rolled back"
        tags.findAll()*.name == ["first"]
    }

    private static Throwable rootCause(Throwable e) {
        while (e.cause != null && e.cause != e) {
            e = e.cause
        }
        return e
    }
}
