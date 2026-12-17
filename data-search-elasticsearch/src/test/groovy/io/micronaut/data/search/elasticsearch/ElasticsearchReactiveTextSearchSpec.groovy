package io.micronaut.data.search.elasticsearch

import groovy.transform.Memoized
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.search.document.runtime.AsyncSearchTransport
import io.micronaut.data.search.document.runtime.DocumentSearchRepositoryOperations
import io.micronaut.data.search.tck.AbstractReactiveTextSearchSpec
import io.micronaut.data.search.tck.repositories.AsyncBookSearchRepository
import io.micronaut.data.search.tck.entities.Book
import io.micronaut.data.search.tck.repositories.ReactorBookSearchRepository
import io.micronaut.test.support.TestPropertyProvider

import java.util.concurrent.CompletionException

import static io.micronaut.data.search.document.conf.DocumentSearchConfiguration.Refresh.WAIT_FOR

class ElasticsearchReactiveTextSearchSpec extends AbstractReactiveTextSearchSpec implements TestPropertyProvider {

    @Override
    Map<String, String> getProperties() {
        return ElasticsearchTestContainer.properties()
    }

    @Memoized
    @Override
    ReactorBookSearchRepository getBookSearchRepository() {
        return context.getBean(ElasticsearchReactorBookSearchRepository)
    }

    @Memoized
    @Override
    AsyncBookSearchRepository getAsyncBookSearchRepository() {
        return context.getBean(ElasticsearchAsyncBookSearchRepository)
    }

    void "an async create of an existing id says the document exists"() {
        given:
        def operations = context.getBean(DocumentSearchRepositoryOperations)
        AsyncSearchTransport transport = operations.transport.async()
        def index = operations.getIndexName(Book)
        def id = UUID.randomUUID().toString()
        transport.create(index, id, [title: "Baking Bread"], WAIT_FOR).toCompletableFuture().join()

        when:
        transport.create(index, id, [title: "Baking Cakes"], WAIT_FOR).toCompletableFuture().join()

        then:
        CompletionException e = thrown()
        e.cause instanceof DataAccessException
        e.cause.message == "A document with id " + id + " already exists in index " + index
    }

    void "live reactive unversioned and versioned updates reject stale and deleted docs without recreating them"() {
        given:
        def b1 = bookSearchRepository.save(new Book("Reactive Unversioned", "Desc", "Auth", 50)).block()
        def missing = new Book("Reactive Ghost", "Desc", "Auth", 10)
        missing.id = UUID.randomUUID()
        def versioned = context.getBean(ReactiveVersionedBookRepository)
        def v1 = versioned.save(new VersionedBook("rv-1", "Reactive Initial")).block()

        when:
        b1.title = "Reactive Updated"
        bookSearchRepository.update(b1).block()
        bookSearchRepository.update(missing).block()

        then:
        bookSearchRepository.findById(b1.id).block().title == "Reactive Updated"
        bookSearchRepository.findById(missing.id).blockOptional().empty

        when:
        def initialVersion = v1.version
        def stale = new VersionedBook("rv-1", "Stale")
        stale.version = initialVersion
        v1.title = "Reactive v2"
        def v2 = versioned.update(v1).block()

        then:
        v2.version == initialVersion + 1
        versioned.findById("rv-1").block().title == "Reactive v2"

        when:
        versioned.update(stale).block()

        then:
        thrown(OptimisticLockException)

        when:
        versioned.delete(v2).block()
        v2.title = "Reactive Ghost"
        versioned.update(v2).block()

        then:
        thrown(OptimisticLockException)
        versioned.findById("rv-1").blockOptional().empty

        when:
        def v3 = versioned.save(new VersionedBook("rv-2", "Reactive Batch")).block()
        v3.title = "Reactive Batch v2"
        versioned.updateAll([v3, v2]).collectList().block()

        then:
        thrown(OptimisticLockException)
        versioned.findById("rv-2").block().title == "Reactive Batch v2"
        versioned.findById("rv-1").blockOptional().empty

        cleanup:
        bookSearchRepository.deleteById(b1.id).block()
        versioned.deleteAll().block()
    }
}
