package io.micronaut.data.document.mongodb.search

import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.data.document.model.query.builder.MongoQueryBuilder
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQuery
import io.micronaut.data.model.query.builder.sql.VectorScoringDialectSupport
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.search.MatchMode
import io.micronaut.data.model.search.SearchCapability
import io.micronaut.data.model.search.TextSearchSupport
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.mongodb.init.MongoSearchCapabilities
import io.micronaut.data.search.tck.entities.Book
import jakarta.persistence.criteria.Expression
import org.bson.BsonArray
import spock.lang.Shared
import spock.lang.Specification

/**
 * The aggregation pipelines of vector and hybrid scores, counts and capabilities over entities with a
 * {@code @MongoSearchIndex}, rendered without a deployment.
 */
class MongoSearchPipelineSpec extends Specification {

    @Shared
    RuntimeCriteriaBuilder cb = new RuntimeCriteriaBuilder()

    private static String build(PersistentEntityCriteriaQuery<?> query) {
        def rendered = query.build(AnnotationMetadata.EMPTY_METADATA, new MongoQueryBuilder()).getQuery()
        // the pipeline MongoDB parses
        BsonArray.parse(rendered)
        return rendered
    }

    private Expression<Double> vectorScore(root) {
        cb.function(VectorScoringDialectSupport.SCORE_FUNCTION, Double, root.get("embedding"), cb.parameter(Vector, null, Vector.of([1f, 0f, 0f] as float[])))
    }

    private Expression<Double> hybridScore(root, List<Expression<?>> fields, parameter, int candidates = 100) {
        cb.function(TextSearchSupport.HYBRID_SCORE_FUNCTION, Double,
                cb.searchScore(fields, parameter, MatchMode.ANY),
                vectorScore(root),
                new LiteralExpression<>(1d), new LiteralExpression<>(1d), new LiteralExpression<>(candidates))
    }

    void "ordering by a vector score alone starts the pipeline with the \$vectorSearch stage"() {
        given:
        PersistentEntityCriteriaQuery<Object> query = cb.createQuery()
        def root = query.from(AtlasArticle)
        query.orderBy(cb.asc(vectorScore(root)))

        when:
        def pipeline = build(query)

        then:
        pipeline.startsWith("[{\$vectorSearch:{index:'vector',path:'embedding',queryVector:{\$mn_qp:0},numCandidates:1000,limit:100}}")
        pipeline.contains("{\$sort:{__micronaut_sort_0:1}}")
    }

    void "a post-filtered \$vectorSearch over-fetches candidates while preserving the caller's trailing limit"() {
        given:
        def unfiltered = cb.createQuery()
        def r1 = unfiltered.from(AtlasArticle)
        unfiltered.orderBy(cb.asc(vectorScore(r1)))
        unfiltered.limit(5)

        def filtered = cb.createQuery()
        def r2 = filtered.from(AtlasArticle)
        filtered.where(cb.equal(r2.get("title"), cb.parameter(String, null, "Ada")))
        filtered.orderBy(cb.asc(vectorScore(r2)))
        filtered.limit(5)

        when:
        def unfilteredPipeline = build(unfiltered)
        def filteredPipeline = build(filtered)

        then:
        unfilteredPipeline.startsWith("[{\$vectorSearch:{index:'vector',path:'embedding',queryVector:{\$mn_qp:0},numCandidates:100,limit:5}}")
        unfilteredPipeline.endsWith("{\$limit:5}]")
        filteredPipeline.startsWith("[{\$vectorSearch:{index:'vector',path:'embedding',queryVector:{\$mn_qp:1},numCandidates:1000,limit:100}}")
        filteredPipeline.contains("{\$match:{title:{\$eq:{\$mn_qp:0}}}}")
        filteredPipeline.endsWith("{\$limit:5}]")
    }

    void "ordering by a hybrid score alone starts the pipeline with the \$rankFusion stage"() {
        given:
        PersistentEntityCriteriaQuery<Object> query = cb.createQuery()
        def root = query.from(AtlasArticle)
        def parameter = cb.parameter(String, null, "bread")
        List<Expression<?>> fields = [root.get("title"), root.get("body")]
        query.where(cb.textMatch(fields, parameter, MatchMode.ANY))
        query.orderBy(cb.desc(hybridScore(root, fields, parameter)))

        when:
        def pipeline = build(query)

        then: "the fused score is tested in a temporary field, as no field selects it"
        pipeline.startsWith("[{\$rankFusion:")
        pipeline.contains("{\$addFields:{__micronaut_fused_score:{\$meta:'score'}}},{\$match:{__micronaut_fused_score:{\$gt:0}}},{\$unset:['__micronaut_fused_score']}")
        pipeline.endsWith("{\$addFields:{__micronaut_sort_0:{\$meta:'score'}}},{\$sort:{__micronaut_sort_0:-1}},{\$unset:['__micronaut_sort_0']}]")
    }

    void "a hybrid score without a search predicate is rejected"() {
        given:
        PersistentEntityCriteriaQuery<Object> query = cb.createQuery()
        def root = query.from(AtlasArticle)
        def parameter = cb.parameter(String, null, "bread")
        query.orderBy(cb.desc(hybridScore(root, [root.get("title")], parameter)))

        when:
        build(query)

        then:
        def e = thrown(UnsupportedOperationException)
        e.message.contains("needs a text match")
    }

    void "a hybrid search fuses between 1 and 10000 candidates"() {
        given:
        PersistentEntityCriteriaQuery<Object> query = cb.createQuery()
        def root = query.from(AtlasArticle)
        def parameter = cb.parameter(String, null, "bread")
        List<Expression<?>> fields = [root.get("title")]
        query.where(cb.textMatch(fields, parameter, MatchMode.ANY))
        query.orderBy(cb.desc(hybridScore(root, fields, parameter, candidates)))

        when:
        build(query)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("between 1 and 10000 candidates")

        where:
        candidates << [0, 10001, Integer.MAX_VALUE]
    }

    void "a pure search count counts the hits with \$searchMeta"() {
        given:
        PersistentEntityCriteriaQuery<Long> query = cb.createQuery(Long)
        def root = query.from(AtlasBook)
        def parameter = cb.parameter(String, null, "coffee")
        query.select(cb.count(root))
        query.where(cb.textMatch([root.get("title")] as List<Expression<?>>, parameter, MatchMode.ANY))

        expect:
        build(query) == "[{\$searchMeta:{index:'default',compound:{must:[{\$mn_qp:0,\$mn_search:'ANY',\$mn_paths:['title'],\$mn_boosts:{title:10}}]},count:{type:'total'}}},{\$project:{result:'\$count.total'}}]"
    }

    void "a search count with another condition still counts the matched documents"() {
        given:
        PersistentEntityCriteriaQuery<Long> query = cb.createQuery(Long)
        def root = query.from(AtlasBook)
        def parameter = cb.parameter(String, null, "coffee")
        query.select(cb.count(root))
        query.where(cb.and(cb.textMatch([root.get("title")] as List<Expression<?>>, parameter, MatchMode.ANY), cb.equal(root.get("author"), "Jane")))

        when:
        def pipeline = build(query)

        then:
        pipeline.startsWith("[{\$search:")
        pipeline.contains("{\$match:{author:")
        pipeline.endsWith("{\$count:'result'}]")
    }

    void "the compile-time capabilities agree with the ones MongoSearchCapabilities reports at runtime"() {
        given:
        def builder = new MongoQueryBuilder()
        def entity = new RuntimePersistentEntity(type)
        def registry = Stub(RuntimeEntityRegistry) {
            getEntity(type) >> entity
        }
        def runtime = new MongoSearchCapabilities(registry)

        expect:
        SearchCapability.values().findAll { builder.supportsSearchCapability(entity, it) } as Set == runtime.getSearchCapabilities(type)

        where:
        type << [AtlasBook, AtlasArticle, Book]
    }

    void "euclidean vector distance guards non-positive scores"() {
        given:
        PersistentEntityCriteriaQuery<Object> query = cb.createQuery()
        def root = query.from(EuclideanVectorItem)
        query.orderBy(cb.asc(vectorScore(root)))

        when:
        def pipeline = build(query)

        then:
        pipeline.contains("\$cond:")
        pipeline.contains("\$gt:")
        pipeline.contains("\$divide:")
    }

    @io.micronaut.data.annotation.MappedEntity("euclidean_item")
    @io.micronaut.data.mongodb.annotation.MongoSearchIndex(similarity = io.micronaut.data.mongodb.annotation.MongoSearchIndex.Similarity.EUCLIDEAN)
    static class EuclideanVectorItem {
        @io.micronaut.data.annotation.Id
        String id
        @jakarta.persistence.Column(length = 3)
        io.micronaut.data.model.vector.FloatVector embedding
    }
}
