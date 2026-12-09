package io.micronaut.data.graph.model

import spock.lang.Specification
import spock.lang.Unroll

/**
 * Checks which names are written into graph queries without quoting.
 */
class GraphEntitiesSpec extends Specification {

    @Unroll
    void "#name is a plain identifier: #plain"() {
        expect:
        GraphEntities.isPlainIdentifier(name) == plain
        GraphEntities.escapeName(name) == (plain ? name : '`' + name + '`')

        where:
        name       | plain
        'title'    | true
        'A1_b'     | true
        'graph'    | true
        'Graph'    | true
        'count'    | true
        'User'     | false
        'order'    | false
        'Group'    | false
        'MATCH'    | false
        'return'   | false
        'date'     | false
        'café'     | false
        'naïve_x'  | false
        '_hidden'  | false
        '1st'      | false
        'my-label' | false
    }
}
