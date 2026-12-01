package io.micronaut.data.search.elasticsearch

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.data.event.listeners.PostRemoveEventListener
import io.micronaut.data.search.elasticsearch.StubTransportReactiveSpec.StubSearchTransport
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * The versions the blocking operations send for the writes of versioned entities, over the stub transport that
 * checks external versions like the stores.
 */
class VersionedWritesSpec extends Specification {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(["spec.name": "StubTransportReactiveSpec"])

    void setup() {
        def transport = context.getBean(StubSearchTransport)
        transport.indexes.clear()
        transport.versions.clear()
        transport.deleteVersions.clear()
        context.getBean(RemovedRecorder).removed.clear()
    }

    void "the post-remove event receives the entity the pre-remove event left"() {
        given:
        def repository = context.getBean(StampedNoteRepository)
        def saved = repository.save(new StampedNote("s1", null, "Note"))

        when:
        repository.delete(saved)

        then: "the version listener replaced the immutable entity in the pre-remove event"
        def removed = context.getBean(RemovedRecorder).removed
        removed.size() == 1
        removed[0].version() == saved.version() + 1
        context.getBean(StubSearchTransport).deleteVersions == [saved.version()]
    }

    void "a batch delete fires the post-remove event of each deleted entity with the entity the pre-remove event left"() {
        given:
        def repository = context.getBean(StampedNoteRepository)
        def saved = repository.saveAll([new StampedNote("a", null, "A"), new StampedNote("b", null, "B")]).toList()

        when:
        repository.deleteAll(saved)

        then:
        context.getBean(RemovedRecorder).removed*.id() == ["a", "b"]
        context.getBean(RemovedRecorder).removed*.version() == saved*.version().collect { it + 1 }
        repository.count() == 0
    }

    @Singleton
    @Requires(property = "spec.name", value = "StubTransportReactiveSpec")
    static class RemovedRecorder implements PostRemoveEventListener<StampedNote> {

        final List<StampedNote> removed = []

        @Override
        void postRemove(StampedNote entity) {
            removed.add(entity)
        }
    }
}
