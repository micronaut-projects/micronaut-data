package io.micronaut.data.graph.runtime.age

import io.micronaut.data.graph.runtime.GraphEdge
import io.micronaut.data.graph.runtime.GraphNode
import io.micronaut.serde.ObjectMapper
import spock.lang.Shared
import spock.lang.Specification

/**
 * Reads the JSON that Apache AGE 1.6 casts its values to.
 */
class AgeValuesSpec extends Specification {

    @Shared
    ObjectMapper json = ObjectMapper.getDefault()

    void "reads SQL NULL and scalars"() {
        expect:
        AgeValues.read(json, null) == null
        AgeValues.read(json, 'null') == null
        AgeValues.read(json, '3') == 3L
        AgeValues.read(json, '2.5') == 2.5d
        AgeValues.read(json, 'true') == true
        AgeValues.read(json, '"x::vertex \\"q\\""') == 'x::vertex "q"'
    }

    void "reads a vertex as a node"() {
        when:
        def node = AgeValues.read(json, '{"id": 1407374883553281, "label": "P", "properties": {"b": true, "f": 2.5, "i": 3, "name": "x"}}')

        then:
        node instanceof GraphNode
        node.id() == 1407374883553281L
        node.labels() == ["P"]
        node.properties() == [b: true, f: 2.5d, i: 3L, name: "x"]
    }

    void "reads an edge as a relationship"() {
        when:
        def edge = AgeValues.read(json, '{"id": 1688849860263937, "label": "R", "end_id": 1407374883553282, "start_id": 1407374883553281, "properties": {"w": 1}}')

        then:
        edge instanceof GraphEdge
        edge.id() == 1688849860263937L
        edge.type() == "R"
        edge.startId() == 1407374883553281L
        edge.endId() == 1407374883553282L
        edge.properties() == [w: 1L]
    }

    void "reads nodes inside maps and lists"() {
        when:
        def value = AgeValues.read(json, '{"k": {"id": 1, "label": "P", "properties": {}}, "l": [{"id": 2, "label": "Q", "properties": {"a": 1}}, 3]}')

        then:
        value instanceof Map
        value.k instanceof GraphNode
        value.l[0] instanceof GraphNode
        value.l[0].labels() == ["Q"]
        value.l[1] == 3L
    }

    void "a map with other members or other types stays a map"() {
        expect:
        AgeValues.read(json, text) instanceof Map

        where:
        text << [
            '{"id": 1, "label": "P", "properties": {}, "extra": 1}',
            '{"id": "1", "label": "P", "properties": {}}',
            '{"id": 1, "label": 2, "properties": {}}',
            '{"id": 1, "label": "P", "properties": []}',
            '{"id": 1, "label": "R", "start_id": "a", "end_id": 2, "properties": {}}',
            '{"id": 1, "label": "P"}'
        ]
    }
}
