package io.micronaut.data.age.operations

import io.micronaut.data.graph.model.query.PathQueryDefinition
import io.micronaut.data.graph.model.query.builder.AgeStatements
import spock.lang.Specification

class AgeStatementsSpec extends Specification {

    void "name the result columns after the last RETURN clause"() {
        expect:
        AgeStatements.wrap(cypher).endsWith(columns)

        where:
        cypher                                                                                     | columns
        'MATCH (n:Movie) RETURN n'                                                                 | '("n" ag_catalog.agtype)'
        'MATCH (n:Movie) RETURN n.title AS title, n.released AS released ORDER BY n.title LIMIT 2' | '("title" ag_catalog.agtype, "released" ag_catalog.agtype)'
        'MATCH (n:Movie) RETURN count(n) AS result'                                                | '("result" ag_catalog.agtype)'
        'MATCH (n:Movie) RETURN DISTINCT n'                                                        | '("n" ag_catalog.agtype)'
        'MATCH (n) WITH n, collect({rel: r, node: j}) AS j_roles RETURN n, j_roles'                | '("n" ag_catalog.agtype, "j_roles" ag_catalog.agtype)'
        'MATCH (s)-[r]-(e) RETURN r, startNode(r) AS f, endNode(r) AS t'                           | '("r" ag_catalog.agtype, "f" ag_catalog.agtype, "t" ag_catalog.agtype)'
        "MATCH (m) WHERE m.title = 'RETURN x, y' RETURN m"                                         | '("m" ag_catalog.agtype)'
        'MATCH (m {title: $title}) SET m.votes = 1'                                                | '("result" ag_catalog.agtype)'
        'MATCH (n) RETURN n.title'                                                                 | '("n.title" ag_catalog.agtype)'
        'MATCH (n) RETURN n AS `the node`'                                                         | '("the node" ag_catalog.agtype)'
        'MATCH (n) RETURN n.limit AS limit, n.order AS order, n.skip, $skip AS s ORDER BY n.order' | '("limit" ag_catalog.agtype, "order" ag_catalog.agtype, "n.skip" ag_catalog.agtype, "s" ag_catalog.agtype)'
        'MATCH (n) // RETURN x AS y\nRETURN n'                                                     | '("n" ag_catalog.agtype)'
        'MATCH (n) /* RETURN x AS y */ RETURN n'                                                   | '("n" ag_catalog.agtype)'
        'RETURN 1 AS value /* note */'                                                             | '("value" ag_catalog.agtype)'
        'RETURN /* note */ DISTINCT n.a AS a, // first\n n.b /* second */'                         | '("a" ag_catalog.agtype, "n.b" ag_catalog.agtype)'
        "RETURN 'a AS b'"                                                                          | '("\'a AS b\'" ag_catalog.agtype)'
        'MATCH (n) RETURN DISTINCT\nn.title AS title'                                              | '("title" ag_catalog.agtype)'
        'MATCH (n) RETURN DISTINCT\tn'                                                             | '("n" ag_catalog.agtype)'
        'MATCH (n) RETURN DISTINCT/* all */n'                                                      | '("n" ag_catalog.agtype)'
        'MATCH (n) RETURN n.distinctName'                                                          | '("n.distinctName" ag_catalog.agtype)'
        'MATCH (n) RETURN n;'                                                                      | '("n" ag_catalog.agtype)'
        'MATCH (n) RETURN n AS m ; // done'                                                        | '("m" ag_catalog.agtype)'
    }

    void "select the result columns as JSON text"() {
        given:
        def statement = AgeStatements.forGraph(AgeStatements.wrap(cypher), "movies")

        expect:
        AgeStatements.readingJson(statement) == "SELECT " + columns.collect {
            "(ag_catalog.agtype_to_json(ag_catalog.agtype_build_list(r.$it)) -> 0)::text AS $it"
        }.join(", ") + " FROM (" + statement + ") AS r"

        where:
        cypher                                          | columns
        'MATCH (n:Movie) RETURN n'                      | ['"n"']
        'MATCH (n) WHERE n.title = $t RETURN n, n.title' | ['"n"', '"n.title"']
        'MATCH (n) RETURN n AS `the "node"`'            | ['"the ""node"""']
        'MATCH (m {title: $title}) SET m.votes = 1'     | ['"result"']
        "MATCH (m) WHERE m.title = ') AS (' RETURN m"   | ['"m"']
    }

    void "a statement that is not a cypher() call is not changed to select JSON"() {
        expect:
        AgeStatements.readingJson(sql) == sql

        where:
        sql << ['CREATE INDEX ON movies."Movie" (id)', 'SELECT 1']
    }

    void "a semicolon that ends the query is left out of the statement"() {
        expect:
        AgeStatements.wrap('MATCH (n) RETURN n;') ==
            'SELECT * FROM ag_catalog.cypher(\'$__graph\', $$ MATCH (n) RETURN n $$) AS ("n" ag_catalog.agtype)'
        AgeStatements.wrap("MATCH (n) WHERE n.name = 'a;' RETURN n").contains("n.name = 'a;' RETURN n \$\$")
    }

    void "a query that contains \$\$ is quoted with a tag it does not contain"() {
        when:
        def statement = AgeStatements.wrap('MATCH (n) WHERE n.price = \'$$10\' AND n.tag = \'$cypher$\' AND n.id = $id RETURN n')

        then:
        statement == 'SELECT * FROM ag_catalog.cypher(\'$__graph\', $cypher1$ MATCH (n) WHERE n.price = \'$$10\' AND n.tag = \'$cypher$\' AND n.id = $id RETURN n $cypher1$, ?) AS ("n" ag_catalog.agtype)'
        AgeStatements.takesParameters(statement)
        statement.substring(AgeStatements.cypherStart(statement), AgeStatements.cypherEnd(statement)) ==
            'MATCH (n) WHERE n.price = \'$$10\' AND n.tag = \'$cypher$\' AND n.id = $id RETURN n'
        statement.charAt(AgeStatements.parameterMarker(statement)) == '?' as char
        AgeStatements.forGraph(statement, 'movies').startsWith('SELECT * FROM ag_catalog.cypher(\'movies\', $cypher1$ MATCH')
    }

    void "the parameter marker follows the Cypher query"() {
        given:
        def statement = AgeStatements.wrap('MATCH (n) WHERE n.title = $title RETURN n')

        expect:
        statement.substring(AgeStatements.parameterMarker(statement)) == '?) AS ("n" ag_catalog.agtype)'
        AgeStatements.parameterMarker(AgeStatements.wrap('MATCH (n) RETURN n')) == -1
        AgeStatements.parameterMarker('DO $do$ BEGIN END $do$') == -1
    }

    void "a token the runtime replaces is not a parameter of the query"() {
        expect:
        !AgeStatements.takesParameters(AgeStatements.wrap(cypher))

        where:
        cypher << [
            'MATCH p = (a)-[*1..$__pathLimit]->(b) RETURN p',
            'MATCH p = (a)-[*1..$__maxPathDepth]->(b) RETURN p',
            'MATCH p = (a)$__pathLeft[:KNOWS*1..3]$__pathRight(b) RETURN p',
            'MATCH (n) WHERE EXISTS { MATCH (n)-[:KNOWS*1..$__pathDepth3]->(m) } RETURN n'
        ]
    }

    void "every runtime token of a path query is known"() {
        given: "the tokens the path definition declares"
        def tokens = PathQueryDefinition.declaredFields
            .findAll { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.name.endsWith('_TOKEN') }
            .collect { it.get(null) as String }

        expect:
        tokens.size() >= 5
        tokens.every { token ->
            String reference = token == PathQueryDefinition.CRITERIA_DEPTH_TOKEN ? token + '2' : token
            !AgeStatements.takesParameters(AgeStatements.wrap('MATCH (n) WHERE n.x = ' + reference + ' RETURN n'))
        }
    }

    void "a tenant cannot use the graph of any data source"() {
        expect:
        AgeStatements.validateTenantGraphName("acme", ["movies", "analytics"] as Set) == "acme"

        when:
        AgeStatements.validateTenantGraphName("analytics", ["movies", "analytics"] as Set)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("graph name [analytics]")
    }

    void "wrap a query in a cypher() call for the graph token"() {
        expect:
        AgeStatements.wrap('MATCH (n) WHERE n.title = $title RETURN n') ==
            'SELECT * FROM ag_catalog.cypher(\'$__graph\', $$ MATCH (n) WHERE n.title = $title RETURN n $$, ?) AS ("n" ag_catalog.agtype)'
        AgeStatements.wrap('MATCH (n) DETACH DELETE n') ==
            'SELECT * FROM ag_catalog.cypher(\'$__graph\', $$ MATCH (n) DETACH DELETE n $$) AS ("result" ag_catalog.agtype)'
        AgeStatements.forGraph(AgeStatements.wrap('MATCH (n) RETURN n'), 'movies').startsWith('SELECT * FROM ag_catalog.cypher(\'movies\', $$ MATCH')
        AgeStatements.forGraph(AgeStatements.wrap("RETURN '\$__graph' AS name"), 'movies').contains("\$\$ RETURN '\$__graph' AS name \$\$")
    }

    void "take the parameter map only when the query refers to parameters"() {
        expect:
        AgeStatements.takesParameters(AgeStatements.wrap('MATCH (n) WHERE n.title = $title RETURN n'))
        !AgeStatements.takesParameters(AgeStatements.wrap('MATCH (n) RETURN n'))
        !AgeStatements.takesParameters(AgeStatements.wrap("MATCH (n) WHERE n.title = '\$title' RETURN n"))
        !AgeStatements.takesParameters(AgeStatements.wrap('MATCH p = (a)-[*1..$__pathLimit]->(b) RETURN p'))
        !AgeStatements.takesParameters(AgeStatements.wrap('MATCH (n) // $title\nRETURN n'))
        !AgeStatements.takesParameters(AgeStatements.wrap('MATCH (n) /* $title */ RETURN n'))
        AgeStatements.takesParameters(AgeStatements.wrap('MATCH (n) WHERE n.id = $__id RETURN n'))
    }

    void "find the Cypher query inside a statement"() {
        given:
        def statement = AgeStatements.wrap('MATCH (n) RETURN n')

        expect:
        statement.substring(AgeStatements.cypherStart(statement), AgeStatements.cypherEnd(statement)) == 'MATCH (n) RETURN n'
        AgeStatements.cypherStart('MATCH (n) RETURN n') == -1
    }

    void "a tenant cannot use the configured graph or a reserved schema"() {
        when:
        AgeStatements.validateTenantGraphName(name, "movies")

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("graph name")

        where:
        name << ["movies", "public", "PUBLIC", "ag_catalog", "pg_catalog", "pg_toast", "information_schema", "acme; DROP TABLE x"]
    }

    void "a graph name that PostgreSQL would truncate is rejected"() {
        given:
        def graph = "g" * 63

        expect:
        AgeStatements.validateGraphName(graph) == graph

        when: "the name of a tenant is that of the configured graph once it is truncated"
        AgeStatements.validateTenantGraphName(graph + "x", graph)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("longer than 63 characters")
    }

    void "a tenant can use a graph of its own"() {
        expect:
        AgeStatements.validateTenantGraphName("acme", "movies") == "acme"
        AgeStatements.validateTenantGraphName("Movies", "movies") == "Movies"
        AgeStatements.validateTenantGraphName("tenant_public", "movies") == "tenant_public"
    }

    void "reject what AGE cannot run"() {
        when:
        AgeStatements.validateGraphName("movies; DROP TABLE x")

        then:
        thrown(IllegalArgumentException)

        when:
        AgeStatements.wrap(star)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains("RETURN *")

        where:
        star << ['MATCH (n) RETURN *', 'MATCH (n) RETURN n, *', 'MATCH (n) RETURN DISTINCT *', 'MATCH (n) RETURN *;']
    }
}
