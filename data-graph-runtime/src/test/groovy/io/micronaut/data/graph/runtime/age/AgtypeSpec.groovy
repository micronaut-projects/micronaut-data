package io.micronaut.data.graph.runtime.age

import io.micronaut.data.graph.runtime.GraphEdge
import io.micronaut.data.graph.runtime.GraphNode
import io.micronaut.data.graph.runtime.GraphPathValue
import spock.lang.Specification


class AgtypeSpec extends Specification {

    void "parse scalars"() {
        expect:
        Agtype.parse(text) == value

        where:
        text                | value
        null                | null
        'null'              | null
        '1'                 | 1L
        '-42'               | -42L
        '1.5'               | 1.5d
        '1.5::float'        | 1.5d
        '3::numeric'        | new BigDecimal("3")
        '12345678901234567.89::numeric' | new BigDecimal("12345678901234567.89")
        '99999999999999999999::numeric' | new BigDecimal("99999999999999999999")
        '99999999999999999999' | new BigDecimal("99999999999999999999")
        'true'              | true
        '"a \\"b\\" \\n c"' | 'a "b" \n c'
        '"\\u00e9"'         | 'é'
    }

    void "parse lists and maps"() {
        expect:
        Agtype.parse('[1, "two", [3]]') == [1L, "two", [3L]]
        Agtype.parse('{"a": 1, "b": {"c": null}}') == [a: 1L, b: [c: null]]
        Agtype.parse('[]') == []
        Agtype.parse('{}') == [:]
    }

    void "parse a vertex"() {
        when:
        def node = Agtype.parse('{"id": 844424930131969, "label": "Person", "properties": {"name": "Keanu", "born": 1964}}::vertex')

        then:
        node instanceof GraphNode
        node.id() == 844424930131969L
        node.labels() == ["Person"]
        node.properties() == [name: "Keanu", born: 1964L]
    }

    void "parse an edge"() {
        when:
        def edge = Agtype.parse('{"id": 1125899906842625, "label": "ACTED_IN", "end_id": 844424930131970, "start_id": 844424930131969, "properties": {"roles": ["Neo"]}}::edge')

        then:
        edge instanceof GraphEdge
        edge.type() == "ACTED_IN"
        edge.startId() == 844424930131969L
        edge.endId() == 844424930131970L
        edge.properties() == [roles: ["Neo"]]
    }

    void "parse a path and vertices nested in collections"() {
        when:
        def path = Agtype.parse('[{"id": 1, "label": "Friend", "properties": {"name": "Fred"}}::vertex, {"id": 3, "label": "FRIENDS", "end_id": 2, "start_id": 1, "properties": {}}::edge, {"id": 2, "label": "Friend", "properties": {"name": "Joe"}}::vertex]::path')
        def collected = Agtype.parse('[{"rel": {"id": 3, "label": "R", "end_id": 2, "start_id": 1, "properties": {}}::edge, "node": {"id": 2, "label": "Friend", "properties": {}}::vertex}]')

        then:
        path instanceof GraphPathValue
        path.nodes()*.properties()*.name == ["Fred", "Joe"]
        path.relationships()*.type() == ["FRIENDS"]
        collected[0].rel instanceof GraphEdge
        collected[0].node instanceof GraphNode
    }

    void "reject malformed values"() {
        when:
        Agtype.parse(text)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains(message)
        !e.message.contains('secret')

        where:
        text                                  | message
        '{"a": }'                             | 'Unexpected character'
        '{"secret": "\\u00'                   | 'cut short'
        '{"secret": "\\uzzzz"}'               | 'Invalid unicode escape'
        '[' * 65 + ']' * 65                   | 'nests deeper than 64'
        '[1, 1-2]'                            | 'Malformed number'
        '[1, 1.2.3]'                          | 'Malformed number'
        '[1, -]'                              | 'Malformed number'
        '[1, 99999999999999999999-1]'         | 'Malformed number'
        '{"id": 1, "properties": {"secret": 1}}::vertex' | 'Missing [label]'
        '{"id": 1, "label": 2, "properties": {}}::vertex' | 'not a string'
        '{"id": 1, "start_id": 2, "end_id": 3, "properties": {"secret": 1}}::edge' | 'Missing [label]'
    }

    void "a numeric annotation reads the text of its own number"() {
        expect: "a NaN or infinite numeric is not the number before it"
        Agtype.parse('[123, Infinity::numeric]') == [123L, Double.POSITIVE_INFINITY]
        Agtype.parse('[123, -Infinity::numeric]') == [123L, Double.NEGATIVE_INFINITY]
        Agtype.parse('[1.5, NaN::numeric]')[1].isNaN()
        Agtype.parse('{"a": 7, "b": [1, 2]::numeric}') == [a: 7L, b: [1L, 2L]]

        and: "a numeric keeps its digits"
        Agtype.parse('[1, 0.1::numeric]') == [1L, new BigDecimal("0.1")]
        Agtype.parse('123456789012345678901234567890') == new BigDecimal("123456789012345678901234567890")
    }

    void "parse values nested to the limit"() {
        expect:
        Agtype.parse('[' * 64 + ']' * 64) instanceof List
    }
}
