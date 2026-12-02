package io.micronaut.data.graph.runtime

import spock.lang.Specification

class GraphJsonSpec extends Specification {

    void "parses objects, arrays, primitives, escapes and unicode"() {
        when:
        def parsed = GraphJson.parse('{"name":"Ada","count":42,"ratio":3.5,"active":true,"empty":null,"tags":["graph","\\u0041\\nB\\\\"],"nested":{"ok":false}}')

        then:
        parsed instanceof Map
        parsed.name == "Ada"
        parsed.count == 42L
        parsed.ratio == 3.5d
        parsed.active == true
        parsed.containsKey("empty")
        parsed.empty == null
        parsed.tags == ["graph", "A\nB\\"]
        parsed.nested == [ok: false]
    }

    void "handles empty containers and overflow integers"() {
        expect:
        GraphJson.parse('{}') == [:]
        GraphJson.parse('[]') == []
        GraphJson.parse('-0') == 0L
        GraphJson.parse('9223372036854775808') == new BigInteger("9223372036854775808")
    }

    void "rejects malformed JSON and excessive nesting"() {
        when:
        GraphJson.parse(bad)

        then:
        thrown(IllegalArgumentException)

        where:
        bad << [
            '',
            '   ',
            '{',
            '{"a":1',
            '{"a" 1}',
            '[1, 2',
            '[1,,2]',
            '{"a": "unterminated',
            '"\\uZZZZ"',
            '"bad\ncontrol"',
            '{"a": 1} extra',
            '[' * 65 + '1' + ']' * 65
        ]
    }
}
