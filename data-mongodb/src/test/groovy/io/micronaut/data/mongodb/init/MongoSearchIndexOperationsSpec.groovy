package io.micronaut.data.mongodb.init

import com.mongodb.client.ListCollectionNamesIterable
import com.mongodb.client.ListSearchIndexesIterable
import com.mongodb.client.MongoClient
import com.mongodb.client.MongoCollection
import com.mongodb.client.MongoCursor
import com.mongodb.client.MongoDatabase
import com.mongodb.client.model.SearchIndexModel
import io.micronaut.context.annotation.EachBean
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.mongodb.operations.MongoCollectionNameProvider
import io.micronaut.data.mongodb.operations.MongoDatabaseNameProvider
import org.bson.Document
import spock.lang.Specification

/**
 * {@link MongoSearchIndexOperations} against a stubbed client.
 */
class MongoSearchIndexOperationsSpec extends Specification {

    MongoDatabase database = Mock(MongoDatabase)
    MongoCollection<Document> collection = Mock(MongoCollection)
    MongoClient client = Stub(MongoClient) {
        getDatabase("db") >> database
    }
    RuntimePersistentEntity<VectorOnlyItem> entity = new RuntimePersistentEntity(VectorOnlyItem)
    MongoSearchIndexOperations operations = new MongoSearchIndexOperations(client,
            Stub(MongoDatabaseNameProvider) { provide(_) >> "db" },
            Stub(MongoCollectionNameProvider) { provide(_) >> "vector_only_item" },
            Stub(RuntimeEntityRegistry) { getEntity(VectorOnlyItem) >> entity })

    private MongoCursor cursor(List items) {
        def iterator = items.iterator()
        Stub(MongoCursor) {
            hasNext() >> { iterator.hasNext() }
            next() >> { iterator.next() }
        }
    }

    private ListSearchIndexesIterable<Document> searchIndexes(List<Document> indexes) {
        def iterable = Stub(ListSearchIndexesIterable)
        iterable.iterator() >> { cursor(indexes) }
        return iterable
    }

    private static Document index(String name, String status, boolean queryable = status == "READY") {
        new Document("name", name).append("status", status).append("queryable", queryable)
    }

    void "the vector index of an entity without search fields is its search index"() {
        expect:
        MongoSearchIndexOperations.searchIndexNames(entity) == ["vector"]
    }

    void "an entity without search fields has its vector index checked, created and dropped"() {
        given:
        database.getCollection("vector_only_item") >> collection
        ListCollectionNamesIterable noCollections = Stub(ListCollectionNamesIterable)
        noCollections.iterator() >> { cursor([]) }

        when:
        def exists = operations.exists(VectorOnlyItem)

        then:
        1 * collection.listSearchIndexes() >> searchIndexes([index("vector", "READY")])
        exists

        when: "the collection does not exist yet, so it is created first"
        operations.create(VectorOnlyItem)

        then:
        1 * database.listCollectionNames() >> noCollections
        1 * database.createCollection("vector_only_item")
        1 * collection.listSearchIndexes() >> searchIndexes([])
        1 * collection.createSearchIndexes({ List<SearchIndexModel> models -> models*.name == ["vector"] })

        when:
        operations.drop(VectorOnlyItem)

        then:
        2 * collection.listSearchIndexes() >>> [searchIndexes([index("vector", "READY")]), searchIndexes([])]
        1 * collection.dropSearchIndex("vector")
    }

    void "the search indexes are queryable once every index of the entity is listed and ready"() {
        given:
        MongoCollection<Document> listing = Stub(MongoCollection)
        listing.listSearchIndexes() >> searchIndexes(listed)

        expect:
        MongoSearchIndexOperations.isQueryable(listing, ["default", "vector"], VectorOnlyItem) == queryable

        where:
        listed                                                                         | queryable
        []                                                                             | false
        [index("default", "READY")]                                                    | false
        [index("default", "READY"), index("vector", "PENDING")]                        | false
        [index("default", "READY"), index("vector", "READY", false)]                   | false
        [index("default", "READY"), index("vector", "READY")]                          | true
        [index("default", "READY"), index("vector", "READY"), index("other", "BUILDING")] | true
    }

    void "a search index MongoDB failed to build fails the sync at once"() {
        given:
        database.getCollection("vector_only_item") >> collection
        collection.listSearchIndexes() >> searchIndexes([index("vector", "FAILED").append("message", "bad definition")])

        when:
        long start = System.nanoTime()
        operations.sync(VectorOnlyItem)

        then:
        def e = thrown(DataAccessException)
        e.message.contains("failed to build: bad definition")
        System.nanoTime() - start < 10_000_000_000L
    }

    void "there is one bean per MongoDB client"() {
        expect:
        MongoSearchIndexOperations.getAnnotation(EachBean).value() == MongoClient
    }
}
