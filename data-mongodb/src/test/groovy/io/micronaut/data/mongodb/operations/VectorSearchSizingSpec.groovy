package io.micronaut.data.mongodb.operations

import org.bson.BsonDocument
import org.bson.conversions.Bson
import spock.lang.Specification

/**
 * Sizes the {@code $vectorSearch} stage of a pipeline for the page a query asks for.
 */
class VectorSearchSizingSpec extends Specification {

    private static List<Bson> pipeline() {
        [BsonDocument.parse("{\$vectorSearch:{index:'vector',path:'embedding',queryVector:[1.0],numCandidates:100,limit:10}}")]
    }

    private static List<Bson> filteredPipeline() {
        [
            BsonDocument.parse("{\$vectorSearch:{index:'vector',path:'embedding',queryVector:[1.0],numCandidates:100,limit:10}}"),
            BsonDocument.parse("{\$match:{author:'A'}}")
        ]
    }

    void "a page ending within the stage's limit leaves it as it is"() {
        given:
        def pipeline = pipeline()

        when:
        DefaultMongoPreparedQuery.sizeVectorSearch(pipeline, 10)

        then:
        pipeline[0].toBsonDocument().getDocument('$vectorSearch').getInt32("limit").value == 10
    }

    void "a post-filtered vector search over-fetches candidates so the trailing \$match does not under-deliver"() {
        given:
        def pipeline = filteredPipeline()

        when:
        DefaultMongoPreparedQuery.sizeVectorSearch(pipeline, required)

        then:
        def stage = pipeline[0].toBsonDocument().getDocument('$vectorSearch')
        stage.getInt32("limit").value == expectedLimit
        stage.getInt32("numCandidates").value == expectedCandidates
        stage.getInt32("numCandidates").value >= stage.getInt32("limit").value

        where:
        required | expectedLimit | expectedCandidates
        10L      | 100           | 1000
        30L      | 300           | 3000
        1500L    | 10000         | 10000
    }

    void "a page ending past the stage's limit widens it"() {
        given:
        def pipeline = pipeline()

        when:
        DefaultMongoPreparedQuery.sizeVectorSearch(pipeline, 2000)

        then:
        def stage = pipeline[0].toBsonDocument().getDocument('$vectorSearch')
        stage.getInt32("limit").value == 2000
        stage.getInt32("numCandidates").value == 10000
    }

    void "a page ending past the 10000 neighbours of a vector search is rejected, also beyond the int range"() {
        when:
        DefaultMongoPreparedQuery.sizeVectorSearch(pipeline(), required)

        then:
        thrown(IllegalArgumentException)

        where: "an offset of 2^32 used to wrap around to a page that seemed to fit"
        required << [10001L, 4294967296L + 10L, Long.MAX_VALUE]
    }
}
