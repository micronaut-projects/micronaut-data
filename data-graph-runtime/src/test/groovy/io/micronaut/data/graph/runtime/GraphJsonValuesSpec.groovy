package io.micronaut.data.graph.runtime

import io.micronaut.serde.ObjectMapper
import spock.lang.Shared
import spock.lang.Specification

class GraphJsonValuesSpec extends Specification {

    @Shared
    ObjectMapper json = ObjectMapper.getDefault()

    void "reads objects, arrays and scalars as standard Java values"() {
        when:
        def value = GraphJsonValues.read(json, '{"name":"Ada","count":42,"ratio":3.5,"active":true,"empty":null,"tags":["graph","\\u0041\\nB\\\\"],"nested":{"ok":false}}')

        then:
        value instanceof Map
        value.name == "Ada"
        value.count == 42L
        value.count instanceof Long
        value.ratio == 3.5d
        value.ratio instanceof Double
        value.active == true
        value.containsKey("empty")
        value.empty == null
        value.tags == ["graph", "A\nB\\"]
        value.nested == [ok: false]
    }

    void "reads empty containers, null and large integers"() {
        expect:
        GraphJsonValues.read(json, '{}') == [:]
        GraphJsonValues.read(json, '[]') == []
        GraphJsonValues.read(json, 'null') == null
        GraphJsonValues.read(json, '-0') == 0L
        GraphJsonValues.read(json, '9223372036854775808') == new BigInteger("9223372036854775808")
    }

    void "passes each object to the function after its members"() {
        when:
        def value = GraphJsonValues.read(json, '{"a":{"b":1},"c":[{"d":2}]}') { Map<String, Object> map -> map.size() }

        then:
        value == 2
    }

    void "rejects malformed JSON"() {
        when:
        GraphJsonValues.read(json, bad)

        then:
        thrown(IllegalArgumentException)

        where:
        bad << ['{', '{"a":1', '{"a" 1}', '[1, 2', '{"a": "unterminated']
    }
}
