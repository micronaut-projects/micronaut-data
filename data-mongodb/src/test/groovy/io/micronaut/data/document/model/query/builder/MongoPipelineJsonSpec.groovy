package io.micronaut.data.document.model.query.builder

import org.bson.BsonDocument
import spock.lang.Specification

/**
 * The relaxed JSON the {@link MongoQueryBuilder} renders, parsed back the way MongoDB parses it.
 */
class MongoPipelineJsonSpec extends Specification {

    private static Map<String, Object> map(Object... entries) {
        Map<String, Object> map = new LinkedHashMap<>()
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], entries[i + 1])
        }
        return map
    }

    void "valid keys and values render as before"() {
        expect:
        MongoPipelineJson.toJsonString(map('$match', map('title', 'x', 'a.b', 1, '$in', ['it\'s', 'back\\slash'], 'é', true))) ==
                '{$match:{title:\'x\',\'a.b\':1,$in:[\'it\\\'s\',\'back\\\\slash\'],é:true}}'
    }

    void "an empty document or array left out last leaves no dangling comma"() {
        expect:
        MongoPipelineJson.toJsonString(map('a', 1, 'b', [:], 'c', [])) == '{a:1}'
        MongoPipelineJson.toJsonString(map('a', [:], 'b', 1)) == '{b:1}'
        MongoPipelineJson.toJsonString(map('a', 1, 'b', [:], 'c', 2)) == '{a:1,c:2}'
    }

    void "a key is escaped like a string value"() {
        when:
        def json = MongoPipelineJson.toJsonString(map(key, 1))

        then:
        json == expected
        BsonDocument.parse(json).keySet() == [key] as Set

        where:
        key           | expected
        "it's"        | "{'it\\'s':1}"
        "back\\slash" | "{'back\\\\slash':1}"
        ""            | "{'':1}"
        "0a"          | "{'0a':1}"
        "1"           | "{'1':1}"
        "line\nbreak" | "{'line\\nbreak':1}"
    }

    void "control characters in a string are escaped and read back unchanged"() {
        given:
        String value = "a\nb\rc\td\be\ff\u0001g'h\\i"

        when:
        def json = MongoPipelineJson.toJsonString(map('v', value))

        then:
        json == "{v:'a\\nb\\rc\\td\\be\\ff\\u0001g\\'h\\\\i'}"
        !json.chars.any { it < 0x20 }
        BsonDocument.parse(json).getString('v').value == value
    }
}
