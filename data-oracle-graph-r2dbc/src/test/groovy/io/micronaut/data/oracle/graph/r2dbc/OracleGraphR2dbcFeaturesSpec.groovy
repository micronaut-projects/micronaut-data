package io.micronaut.data.oracle.graph.r2dbc

import io.micronaut.context.annotation.Property
import io.micronaut.data.graph.model.criteria.GraphCriteria
import io.micronaut.data.oracle.graph.r2dbc.features.SensorNode
import io.micronaut.data.oracle.graph.r2dbc.features.SensorNodeGraph
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Inject
import reactor.core.publisher.Flux
import spock.lang.Specification

import java.time.OffsetDateTime
import java.time.ZoneOffset

@MicronautTest(transactional = false)
@Property(name = "r2dbc.datasources.default.schema-generate", value = "CREATE_DROP")
@Property(name = "r2dbc.datasources.default.packages", value = "io.micronaut.data.oracle.graph.r2dbc.features")
class OracleGraphR2dbcFeaturesSpec extends Specification {

    @Inject
    SensorNodeGraph sensorNodeGraph

    @Inject
    ConnectionFactory connectionFactory

    void setup() {
        sql('DELETE FROM "SENSORS_LINKS"', 'DELETE FROM "SENSORS"')
    }

    void "IN list expansion handles non-empty and empty lists"() {
        given:
        sensorNodeGraph.saveAll([
            new SensorNode(1L, "alpha", null),
            new SensorNode(2L, "beta", null),
            new SensorNode(3L, "gamma", null)
        ]).collectList().block()

        expect:
        sensorNodeGraph.findByIdIn([1L, 3L]).collectList().block()*.name.sort() == ["alpha", "gamma"]
        sensorNodeGraph.findByIdIn([]).collectList().block() == []
        sensorNodeGraph.findByIdNotIn([1L]).collectList().block()*.name.sort() == ["beta", "gamma"]
    }

    void "OffsetDateTime maps TIMESTAMP WITH TIME ZONE across R2DBC"() {
        given:
        def old = OffsetDateTime.of(2025, 1, 10, 8, 30, 0, 0, ZoneOffset.ofHours(-5))
        def recent = OffsetDateTime.of(2026, 6, 15, 14, 45, 0, 0, ZoneOffset.ofHours(2))
        sensorNodeGraph.saveAll([
            new SensorNode(1L, "old", old),
            new SensorNode(2L, "recent", recent)
        ]).collectList().block()

        when:
        def loaded = sensorNodeGraph.findById(2L).block()
        def afterCutoff = sensorNodeGraph.findByRecordedAtGreaterThan(OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC))
            .collectList().block()

        then:
        loaded.recordedAt != null
        loaded.recordedAt.toInstant() == recent.toInstant()
        afterCutoff*.name == ["recent"]
    }

    void "undirected relationship finders read edges in either direction"() {
        given:
        sensorNodeGraph.saveAll([
            new SensorNode(1L, "one", null),
            new SensorNode(2L, "two", null)
        ]).collectList().block()
        // Oracle repositories do not write relationships: the edge table names its columns after the entity and the relationship
        sql('INSERT INTO sensors_links (sensorNodeId, linksId) VALUES (1, 2)')

        when:
        def forward = sensorNodeGraph.findRelationshipsByLinks(1L, 2L).collectList().block()
        def reverse = sensorNodeGraph.findRelationshipsByLinks(2L, 1L).collectList().block()

        then:
        forward.size() == 1
        forward[0].from().id == 1L
        forward[0].to().id == 2L
        reverse.size() == 1
    }

    void "schemaless @DynamicAttributes JSON column reads and writes with returning operations"() {
        given:
        def node = new SensorNode(1L, "env", null)
        node.attributes = [unit: "celsius", floor: 3]

        when:
        def inserted = sensorNodeGraph.insertReturning(node).block()

        then:
        inserted.attributes["unit"] == "celsius"
        inserted.attributes["floor"] == 3

        when:
        inserted.attributes = [unit: "kelvin", floor: 4, calibrated: true]
        def updated = sensorNodeGraph.updateReturning(inserted).block()
        def matches = sensorNodeGraph.findAll({ root, cb ->
            cb.equal(GraphCriteria.dynamic(root, "unit", String), "kelvin")
        } as PredicateSpecification<SensorNode>).collectList().block()

        then:
        updated.attributes["unit"] == "kelvin"
        updated.attributes["calibrated"] == true
        matches*.id == [1L]
    }

    private void sql(String... statements) {
        Flux.usingWhen(
            connectionFactory.create(),
            (Connection connection) -> Flux.fromArray(statements).concatMap { String statement ->
                Flux.from(connection.createStatement(statement).execute()).concatMap { result -> result.rowsUpdated }
            },
            (Connection connection) -> connection.close()
        ).blockLast()
    }
}
