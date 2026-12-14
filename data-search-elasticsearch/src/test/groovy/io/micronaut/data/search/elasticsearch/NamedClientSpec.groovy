package io.micronaut.data.search.elasticsearch

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch.core.SearchRequest
import co.elastic.clients.elasticsearch.indices.ExistsRequest
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Primary
import io.micronaut.context.annotation.Requires
import io.micronaut.data.runtime.search.SearchIndexOperations
import io.micronaut.data.search.document.runtime.DefaultDocumentSearchReactiveRepositoryOperations
import io.micronaut.data.search.document.runtime.DefaultDocumentSearchRepositoryOperations
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository
import io.micronaut.data.search.elasticsearch.cluster.ClusterNote
import io.micronaut.data.search.elasticsearch.cluster.ClusterNoteRepository
import io.micronaut.data.search.elasticsearch.cluster.LocalNote
import io.micronaut.data.search.elasticsearch.cluster.LocalNoteRepository
import io.micronaut.data.search.elasticsearch.operations.ElasticsearchRepositoryOperations
import io.micronaut.data.search.elasticsearch.transport.ElasticsearchSearchTransport
import io.micronaut.data.annotation.RepositoryConfiguration
import io.micronaut.inject.qualifiers.Qualifiers
import jakarta.inject.Named
import jakarta.inject.Singleton
import spock.lang.Specification

/**
 * A repository named after an {@code ElasticsearchClient} bean uses the cluster of that client: its operations,
 * its async transport and the creation of its indexes.
 */
class NamedClientSpec extends Specification {

    static final FakeElasticsearchTransport DEFAULT = new FakeElasticsearchTransport()
    static final FakeElasticsearchTransport OTHER = new FakeElasticsearchTransport()

    void setup() {
        [DEFAULT, OTHER].each { fake ->
            fake.reset()
            fake.respond("es/indices.exists", true)
            fake.respond("es/search", '{"took":1,"timed_out":false,"_shards":{"total":1,"successful":1,"failed":0},"hits":{"total":{"value":0,"relation":"eq"},"hits":[]}}')
        }
    }

    void "each client has its own operations, named like the client"() {
        given:
        def context = ApplicationContext.run(["spec.name": "NamedClientSpec"])

        expect:
        // the repositories without a name take the operations of the primary client, as the repository interceptor does
        def defaultOperations = context.getBean(ElasticsearchRepositoryOperations)
        def otherOperations = context.getBean(ElasticsearchRepositoryOperations, Qualifiers.byName("other"))
        !defaultOperations.is(otherOperations)
        defaultOperations.transport instanceof ElasticsearchSearchTransport
        otherOperations.transport instanceof ElasticsearchSearchTransport
        ((DefaultDocumentSearchRepositoryOperations) otherOperations).name == "other"
        ((DefaultDocumentSearchRepositoryOperations) defaultOperations).name == "default"
        // the reactive repositories use the async client over the same cluster
        ((DefaultDocumentSearchRepositoryOperations) otherOperations).reactive() instanceof DefaultDocumentSearchReactiveRepositoryOperations

        and: "the repositories select their operations by store type, so another store's default operations cannot clash"
        ElasticsearchRepository.getAnnotation(RepositoryConfiguration).operations() == ElasticsearchRepositoryOperations

        cleanup:
        context.close()
    }

    void "a repository named after a client sends its requests to that client"() {
        given:
        def context = ApplicationContext.run(["spec.name": "NamedClientSpec"])
        DEFAULT.calls.clear()
        OTHER.calls.clear()

        when:
        def other = context.getBean(ClusterNoteRepository).findById("1")
        def local = context.getBean(LocalNoteRepository).findById("2")

        then:
        other.isEmpty()
        local.isEmpty()
        OTHER.endpoints == ["es/search"]
        ((SearchRequest) OTHER.request(0)).index() == ["cluster_notes"]
        DEFAULT.endpoints == ["es/search"]
        ((SearchRequest) DEFAULT.request(0)).index() == ["local_notes"]

        cleanup:
        context.close()
    }

    void "an index is created on the cluster of its repositories only"() {
        given:
        def context = ApplicationContext.run(["spec.name": "NamedClientSpec"])

        expect:
        existsChecked(OTHER).contains("cluster_notes")
        !existsChecked(OTHER).contains("local_notes")
        existsChecked(DEFAULT).contains("local_notes")
        !existsChecked(DEFAULT).contains("cluster_notes")

        when: "the index operations act on the same cluster"
        OTHER.calls.clear()
        DEFAULT.calls.clear()
        context.getBean(SearchIndexOperations).exists(ClusterNote)
        context.getBean(SearchIndexOperations).exists(LocalNote)

        then:
        existsChecked(OTHER) == ["cluster_notes"]
        existsChecked(DEFAULT) == ["local_notes"]

        cleanup:
        context.close()
    }

    void "an index another instance created at the same time does not fail the startup"() {
        given: "the index is missing when checked and exists when the create is rejected"
        def checks = 0
        OTHER.respond("es/indices.exists") { ExistsRequest request ->
            request.index() != ["cluster_notes"] || checks++ > 0
        }
        OTHER.fail("es/indices.create", FakeElasticsearchTransport.error("es/indices.create", 400, "resource_already_exists_exception", "index [cluster_notes] already exists"))

        when:
        def context = ApplicationContext.run(["spec.name": "NamedClientSpec"])

        then:
        noExceptionThrown()
        OTHER.endpoints.count { it == "es/indices.create" } == 1

        cleanup:
        context?.close()
    }

    void "an index create rejected for another reason still fails the startup"() {
        given:
        OTHER.respond("es/indices.exists") { ExistsRequest request -> request.index() != ["cluster_notes"] }
        OTHER.fail("es/indices.create", FakeElasticsearchTransport.error("es/indices.create", 400, "mapper_parsing_exception", "bad mapping"))

        when:
        ApplicationContext.run(["spec.name": "NamedClientSpec"])

        then:
        Exception e = thrown()
        rootCause(e).message.contains("bad mapping")
    }

    private static List<String> existsChecked(FakeElasticsearchTransport fake) {
        return fake.calls.findAll { it.endpoint == "es/indices.exists" }.collectMany { ((ExistsRequest) it.request).index() }
    }

    private static Throwable rootCause(Throwable e) {
        Throwable cause = e
        while (cause.cause != null && cause.cause != cause) {
            cause = cause.cause
        }
        return cause
    }

    @Factory
    @Requires(property = "spec.name", value = "NamedClientSpec")
    static class Clients {

        // the client of the repositories without a name, as the default data source of the SQL repositories
        @Singleton
        @Primary
        ElasticsearchClient defaultClient() {
            return new ElasticsearchClient(DEFAULT)
        }

        @Singleton
        @Named("other")
        ElasticsearchClient otherClient() {
            return new ElasticsearchClient(OTHER)
        }
    }
}
