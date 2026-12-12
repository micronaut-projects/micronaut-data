/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.azure

import com.azure.cosmos.CosmosAsyncClient
import com.azure.cosmos.CosmosAsyncContainer
import com.azure.cosmos.CosmosAsyncDatabase
import com.azure.cosmos.CosmosDiagnostics
import com.azure.cosmos.CosmosItemSerializer
import com.azure.cosmos.models.CosmosBulkItemResponse
import com.azure.cosmos.models.CosmosBulkOperationResponse
import com.azure.cosmos.models.CosmosItemOperation
import com.azure.cosmos.models.CosmosItemOperationType
import com.azure.cosmos.models.FeedResponse
import com.azure.cosmos.models.ModelBridgeInternal
import com.azure.cosmos.models.PartitionKey
import com.azure.cosmos.models.SqlQuerySpec
import com.azure.cosmos.util.CosmosPagedFlux
import com.azure.cosmos.util.UtilBridgeInternal
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.data.azure.entities.bulk.BulkDoc
import io.micronaut.data.azure.repositories.BulkDocRepository
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.cosmos.common.CosmosAccessException
import io.micronaut.data.cosmos.common.CosmosEntity
import io.micronaut.data.cosmos.operations.DefaultReactiveCosmosRepositoryOperations
import io.micronaut.data.repository.jpa.criteria.UpdateSpecification
import jakarta.inject.Singleton
import jakarta.persistence.criteria.CriteriaBuilder
import jakarta.persistence.criteria.CriteriaUpdate
import jakarta.persistence.criteria.Predicate
import jakarta.persistence.criteria.Root
import org.objenesis.ObjenesisStd
import reactor.core.publisher.Flux
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.time.Duration

/**
 * Results of bulk operations, with the responses of the Cosmos SDK stubbed: failed items,
 * items that share their id and partition key, and items that are no longer found.
 */
class CosmosBulkResponsesSpec extends Specification {

    private static final String SPEC_NAME = "CosmosBulkResponsesSpec"
    private static final String REGION = "eu"

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run([
            'azure.cosmos.database.database-name': 'mydb',
            'azure.cosmos.database.packages'     : 'io.micronaut.data.azure.entities.bulk',
            'spec.name'                          : SPEC_NAME
    ])

    @Shared
    BulkDocRepository repository = context.getBean(BulkDocRepository)

    @Shared
    ObjectMapper objectMapper = new ObjectMapper()

    CosmosAsyncContainer container = Mock()

    /**
     * The operations sent to the stubbed bulk execution.
     */
    List<CosmosItemOperation> executed = []

    /**
     * The number of responses of the stubbed bulk execution that were read.
     */
    int emitted

    def setupSpec() {
        // The database initializer, which registers the entities, runs only with an endpoint
        CosmosEntity.create(context.getBean(RuntimeEntityRegistry).getEntity(BulkDoc), null)
    }

    def setup() {
        CosmosAsyncDatabase database = Mock()
        database.getContainer(_ as String) >> container
        Field field = DefaultReactiveCosmosRepositoryOperations.getDeclaredField("cosmosAsyncDatabase")
        field.setAccessible(true)
        field.set(context.getBean(DefaultReactiveCosmosRepositoryOperations), database)
    }

    void "the responses of all items are processed when an item fails with an exception"() {
        given:
            def first = new BulkDoc("1", REGION, "a")
            def failing = new BulkDoc("2", REGION, "b")
            def last = new BulkDoc("3", REGION, "c")
            respondInOrder { CosmosItemOperation op ->
                op.id == "2" ? failure(op, new IllegalStateException("connection reset")) : success(op, 201, "etag-" + op.id)
            }
        when: "the item that fails is followed by an item whose write is committed"
            repository.insertAll([first, failing, last])
        then: "the exception of the failed item is propagated after the other responses were read"
            def e = thrown(CosmosAccessException)
            e.cause instanceof IllegalStateException
            e.cause.message == "connection reset"
            emitted == 3
            executed*.id == ["1", "2", "3"]
        and: "the committed items have their versions"
            first.version == "etag-1"
            failing.version == null
            last.version == "etag-3"
    }

    void "the first item exception is propagated and the responses of a bulk update by query are all read"() {
        given:
            stubQuery([document("1", REGION, "a"), document("2", REGION, "a"), document("3", REGION, "a")])
            respondInOrder { CosmosItemOperation op ->
                op.id == "3" ? success(op, 200, "etag-3") : failure(op, new IllegalStateException("failure of " + op.id))
            }
        when:
            repository.updateAll(setName("a", "b"))
        then:
            def e = thrown(CosmosAccessException)
            e.cause.message == "failure of 1"
            emitted == 3
            executed*.id == ["1", "2", "3"]
    }

    void "a rejected entity does not get the version of a committed entity with the same id and partition key"() {
        given:
            def committed = new BulkDoc("1", REGION, "a")
            def rejected = new BulkDoc("1", REGION, "b")
            respondInOrder { CosmosItemOperation op ->
                op.context.is(committed) ? success(op, 201, "etag-committed") : success(op, 409, null)
            }
        when:
            repository.insertAll([committed, rejected])
        then:
            def e = thrown(CosmosAccessException)
            e.message.contains("status code 409")
            emitted == 2
        and: "each entity is matched with the response of its own operation"
            executed*.context == [committed, rejected]
            committed.version == "etag-committed"
            rejected.version == null
    }

    void "the responses of entities with the same id and partition key are matched when they arrive in another order"() {
        given:
            def rejected = new BulkDoc("1", REGION, "a")
            def committed = new BulkDoc("1", REGION, "b")
            respondInReverseOrder { CosmosItemOperation op ->
                op.context.is(committed) ? success(op, 201, "etag-committed") : success(op, 409, null)
            }
        when:
            repository.insertAll([rejected, committed])
        then:
            def e = thrown(CosmosAccessException)
            e.message.contains("status code 409")
            committed.version == "etag-committed"
            rejected.version == null
    }

    void "a bulk update by query of a document that is deleted after the query is not counted"() {
        given:
            stubQuery([document("1", REGION, "a"), document("2", REGION, "a")])
            respondInOrder { CosmosItemOperation op ->
                op.id == "1" ? success(op, 404, null) : success(op, 200, "etag-" + op.id)
            }
        when:
            def updated = repository.updateAll(setName("a", "b"))
        then: "the replacement is sent to the id and partition of the selected document, which is not found"
            updated == 1
            executed*.id == ["1", "2"]
            executed*.partitionKeyValue == [new PartitionKey(REGION), new PartitionKey(REGION)]
            executed.every { it.operationType == CosmosItemOperationType.REPLACE }
            executed*.item*.get("name")*.textValue() == ["b", "b"]
    }

    void "a bulk update by query that changes the partition key is sent to the partition of the selected document"() {
        given:
            stubQuery([document("1", REGION, "a")])
            respondInOrder { CosmosItemOperation op -> success(op, 400, null) }
        when:
            repository.updateAll(new UpdateSpecification<BulkDoc>() {
                @Override
                Predicate toPredicate(Root<BulkDoc> root, CriteriaUpdate<?> query, CriteriaBuilder criteriaBuilder) {
                    query.set("region", "us")
                    return criteriaBuilder.equal(root.get("name"), "a")
                }
            })
        then: "the document is not written to another partition, the change is rejected"
            def e = thrown(CosmosAccessException)
            e.message.contains("status code 400")
            executed*.id == ["1"]
            executed[0].partitionKeyValue == new PartitionKey(REGION)
            executed[0].item.get("region").textValue() == "us"
    }

    private static UpdateSpecification<BulkDoc> setName(String from, String to) {
        return new UpdateSpecification<BulkDoc>() {
            @Override
            Predicate toPredicate(Root<BulkDoc> root, CriteriaUpdate<?> query, CriteriaBuilder criteriaBuilder) {
                query.set("name", to)
                return criteriaBuilder.equal(root.get("name"), from)
            }
        }
    }

    private ObjectNode document(String id, String region, String name) {
        ObjectNode node = objectMapper.createObjectNode()
        node.put("id", id)
        node.put("region", region)
        node.put("name", name)
        node.put("_etag", "etag-read-" + id)
        return node
    }

    private void stubQuery(List<ObjectNode> documents) {
        CosmosPagedFlux<ObjectNode> results = UtilBridgeInternal.createCosmosPagedFlux({ options ->
            Flux.just(ModelBridgeInternal.createFeedResponse(documents, [:]) as FeedResponse<ObjectNode>)
        })
        container.queryItems(_ as SqlQuerySpec, _, ObjectNode) >> results
    }

    private void respondInOrder(Closure<CosmosBulkOperationResponse<Object>> responder) {
        respond(responder, false)
    }

    private void respondInReverseOrder(Closure<CosmosBulkOperationResponse<Object>> responder) {
        respond(responder, true)
    }

    private void respond(Closure<CosmosBulkOperationResponse<Object>> responder, boolean reverse) {
        container.executeBulkOperations(_ as Flux) >> { Flux<CosmosItemOperation> operations ->
            operations.collectList().flatMapMany { List<CosmosItemOperation> list ->
                executed.addAll(list)
                def responses = list.collect(responder)
                Flux.fromIterable(reverse ? responses.reverse() : responses)
            }.doOnNext { emitted++ }
        }
    }

    private static CosmosBulkOperationResponse<Object> failure(CosmosItemOperation operation, Exception exception) {
        return ModelBridgeInternal.createCosmosBulkOperationResponse(operation, exception, null)
    }

    private static CosmosBulkOperationResponse<Object> success(CosmosItemOperation operation, int statusCode, String eTag) {
        Map<String, String> headers = [:]
        Constructor<CosmosBulkItemResponse> constructor = CosmosBulkItemResponse.getDeclaredConstructor(String, Double.TYPE, ObjectNode, Integer.TYPE, Duration, Integer.TYPE, Map,
                CosmosDiagnostics, CosmosItemSerializer)
        constructor.setAccessible(true)
        CosmosBulkItemResponse response = constructor.newInstance(eTag, 1d, null, statusCode, Duration.ZERO, 0, headers, null, null)
        return ModelBridgeInternal.createCosmosBulkOperationResponse(operation, response, null)
    }

    @Factory
    @Requires(property = "spec.name", value = SPEC_NAME)
    static class StubCosmosClientFactory {

        /**
         * A client that is never connected: its database is replaced by a mock in each test.
         *
         * @return the client
         */
        @Singleton
        @Replaces(CosmosAsyncClient)
        CosmosAsyncClient cosmosAsyncClient() {
            return new ObjenesisStd().newInstance(CosmosAsyncClient)
        }
    }
}
