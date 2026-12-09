package io.micronaut.data.search.elasticsearch.memory

import io.micronaut.context.annotation.Property
import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQueryBuilder
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder
import io.micronaut.data.search.document.query.DocumentSearchQueryBuilder
import io.micronaut.data.search.tck.entities.Article
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.persistence.criteria.Expression
import spock.lang.Specification

/**
 * The values the runtime binds into a query body: numeric ids as strings, null comparisons rejected, unsupported
 * selections reported, and DTO projections read from the source alone.
 */
@MicronautTest(transactional = false)
@Property(name = "spec.name", value = "DocumentSearchOperationsSpec")
@Property(name = "micronaut.data.search.index-prefix", value = "test_")
class DocumentQueryBindingSpec extends Specification {

    @Inject
    InMemorySearchTransport transport

    @Inject
    CounterQueryRepository counters

    @Inject
    StrictNoteRepository strictNotes

    @Inject
    LabelledRepository labelled

    void setup() {
        transport.clear()
    }

    void "numeric ids bind as the strings the ids query requires"() {
        when:
        counters.findByIdInList([1L, 42L])

        then:
        transport.lastBody().startsWith('{"query":{"ids":{"values":["1","42"]}}')
    }

    void "a null compared in a term or a range is rejected with a hint to use IsNull"() {
        when:
        counters.findByValue(null)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("compares the field value with a null value")
        e.message.contains("IsNull")
        transport.bodies.isEmpty()

        when:
        counters.findByValueGreaterThan(null)

        then:
        thrown(IllegalArgumentException)

        when: "a value still binds"
        counters.findByValueGreaterThan(3)

        then:
        transport.lastBody().startsWith('{"query":{"range":{"value":{"gt":3}}}')
    }

    void "an attribute selection reads the attribute from the source of each hit"() {
        given: "the store returns the value as a JSON number of another width"
        transport.indexes.computeIfAbsent("test_counters", { [:] })["7"] = [id: 7L, value: 5L]

        expect:
        counters.findValueByValueGreaterThan(1) == [5]
        transport.lastBody().startsWith('{"query":{"range":{"value":{"gt":1}}}')
    }

    void "selecting one array-valued property returns the whole array of each hit"() {
        given:
        transport.indexes.computeIfAbsent("test_labelled", { [:] })["l1"] = [id: "l1", name: "first", labels: ["a", "b", "c"]]

        when:
        def labels = labelled.findLabelsByName("first")

        then:
        labels.size() == 1
        labels[0] == ["a", "b", "c"] as String[]
    }

    void "a stored number the property cannot hold is a mapping error, not a wrapped value"() {
        given:
        transport.indexes.computeIfAbsent("test_counters", { [:] })["8"] = [id: 8L, value: stored]

        when:
        counters.findByValueGreaterThan(1)

        then:
        def e = thrown(io.micronaut.data.exceptions.DataAccessException)
        e.message.contains("Cannot read the value " + stored + " of property value as java.lang.Integer")

        where:
        stored << [3_000_000_000L, 5.5d]
    }

    void "a whole stored number of another width is read as the property type"() {
        given:
        transport.indexes.computeIfAbsent("test_counters", { [:] })["9"] = [id: 9L, value: 5.0d]

        expect:
        counters.findByValueGreaterThan(1)*.value() == [5]
    }

    void "a DTO projection is read from the source alone, without reading the entity"() {
        given: "a hit filtered by _source to the body, which the entity's constructor rejects"
        transport.indexes.computeIfAbsent("test_strict_notes", { [:] })["n1"] = [body: "only the body"]

        expect:
        strictNotes.bodies() == [new StrictNoteSummary("only the body")]
    }

    void "conditions an inner conjunction moved into the knn filter stay scoring clauses with a minimum score"() {
        given:
        def cb = new RuntimeCriteriaBuilder(Stub(RuntimeEntityRegistry) {
            getEntity(_) >> { Class type -> new RuntimePersistentEntity<Object>(type) }
        })
        PersistentEntityCriteriaQuery<Article> query = cb.createQuery(Article)
        PersistentEntityRoot<Article> root = query.from(Article)
        def near = cb.lessThanOrEqualTo(cb.function(VectorScoringDialectSupport.SCORE_FUNCTION, Double, root.get("embedding"),
                cb.literal(Vector.of([1f, 0f, 0f] as float[]))), cb.literal(0.5d))
        List<Expression<?>> fields = [root.get("title")]
        def match = cb.textMatch(fields, cb.literal("coffee"), MatchMode.ANY)
        def minScore = cb.greaterThanOrEqualTo(cb.searchScore(fields, cb.literal("coffee"), MatchMode.ANY), cb.literal(0.5d))
        query.where(cb.and(cb.and(match, near), minScore))
        String json = ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, new DocumentSearchQueryBuilder()).query
        Map<String, Object> request = io.micronaut.json.JsonMapper.createDefault().readValue(json, Map) as Map<String, Object>

        when:
        def must = (request.query.bool as Map)?.must as List<Map<String, Object>>

        then: "the text match filters the knn search and scores beside it, so min_score compares the summed score"
        request.min_score != null
        must != null
        must.size() == 2
        must.find { it.knn }.knn.filter.simple_query_string
        must.find { !it.knn }.simple_query_string
    }
}
