package io.micronaut.data.search.elasticsearch.memory

import io.micronaut.context.annotation.Property
import io.micronaut.data.model.Pageable
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

/**
 * Batch updates and deletes go to the transport as bulk requests of at most the bulk size, an update never creates
 * a document, and a page counts its total only when it asks for one.
 */
@MicronautTest(transactional = false)
@Property(name = "spec.name", value = "DocumentSearchOperationsSpec")
@Property(name = "micronaut.data.search.index-prefix", value = "test_")
@Property(name = "micronaut.data.search.bulk-size", value = "2")
class BatchWriteSpec extends Specification {

    @Inject
    InMemorySearchTransport transport

    @Inject
    NoteRepository notes

    void setup() {
        transport.clear()
    }

    void "updateAll and deleteAll send one bulk request per bulk-size entities"() {
        given:
        def saved = notes.saveAll([new Note("A", "a", 1), new Note("B", "b", 2), new Note("C", "c", 3)]).toList()
        saved.each { it.pages = it.pages * 10 }

        when:
        def updated = notes.updateAll(saved).toList()

        then:
        transport.bulkUpdateSizes == [2, 1]
        updated*.pages == [10, 20, 30]
        transport.indexes["test_notes"].values()*.pages as Set == [10, 20, 30] as Set

        when:
        notes.deleteAll(saved)

        then:
        transport.bulkDeleteSizes == [2, 1]
        transport.indexes["test_notes"].isEmpty()
    }

    void "an update of an entity the store does not hold creates no document"() {
        given:
        def missing = new Note("Ghost", "never saved", 1)
        missing.id = "missing"

        when:
        notes.update(missing)
        notes.updateAll([missing])

        then:
        !transport.indexes.computeIfAbsent("test_notes", { [:] }).containsKey("missing")
    }

    void "a page counts its total exactly only when the pageable requests it"() {
        given:
        notes.saveAll([new Note("A", "a", 1), new Note("B", "b", 2)])

        when:
        def counted = notes.findByPagesGreaterThan(0, Pageable.from(0, 1))

        then:
        transport.lastBody().contains('"track_total_hits":true')
        counted.totalSize == 2

        when:
        def uncounted = notes.findByPagesGreaterThan(0, Pageable.from(0, 1).withoutTotal())

        then:
        transport.lastBody().contains('"track_total_hits":false')
        !uncounted.hasTotalSize()
    }

    void "BulkDocument factory methods set the create flag explicitly"() {
        given:
        def created = io.micronaut.data.search.document.runtime.SearchTransport.BulkDocument.create("1", [title: "A"])
        def indexed = io.micronaut.data.search.document.runtime.SearchTransport.BulkDocument.index("1", [title: "A"], null)

        expect:
        created.create()
        !indexed.create()
    }
}
