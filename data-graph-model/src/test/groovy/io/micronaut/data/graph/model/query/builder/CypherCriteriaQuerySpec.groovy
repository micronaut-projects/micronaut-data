package io.micronaut.data.graph.model.query.builder

import io.micronaut.context.ApplicationContext
import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.data.annotation.Join
import io.micronaut.data.event.EntityEventListener
import io.micronaut.data.graph.model.criteria.DynamicPropertyExpression
import io.micronaut.data.graph.model.criteria.GraphCriteria
import io.micronaut.data.graph.model.criteria.RelatedPredicate
import io.micronaut.data.graph.model.GraphEntities
import io.micronaut.data.graph.model.query.builder.entities.Contractor
import io.micronaut.data.graph.model.query.builder.entities.Movie
import io.micronaut.data.graph.model.query.builder.entities.Note
import io.micronaut.data.graph.model.query.builder.entities.Person
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot
import io.micronaut.data.model.jpa.criteria.impl.DefaultOrder
import io.micronaut.data.model.jpa.criteria.impl.expression.LiteralExpression
import io.micronaut.data.model.jpa.criteria.impl.predicate.LikePredicate
import io.micronaut.data.model.jpa.criteria.impl.ExpressionVisitor
import io.micronaut.data.model.jpa.criteria.impl.PredicateVisitor
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQueryBuilder
import io.micronaut.data.model.query.builder.QueryResult
import io.micronaut.data.model.runtime.RuntimeAssociation
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.runtime.RuntimePersistentProperty
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder
import jakarta.persistence.criteria.Nulls
import jakarta.persistence.criteria.Root
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Unroll

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.OffsetTime
import java.time.Period
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Checks the Cypher rendered for queries built with the criteria API, which reaches expressions that finders do not.
 */
class CypherCriteriaQuerySpec extends Specification {

    @Shared
    PersistentEntityCriteriaBuilder cb = new RuntimeCriteriaBuilder(new TestEntityRegistry())

    @Unroll
    void "test select query for #description"() {
        expect:
        select(definition) == query

        where:
        description            | definition                                                                                                                                  | query
        'distinct join'        | { q, r -> q.select(r).distinct(true).where(cb.equal(r.join("movies").get("title"), "Matrix")) }                                            | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WHERE a0.title = $p0 WITH DISTINCT n RETURN n'
        'nested sort'          | { q, r -> q.select(r).orderBy(cb.asc(cb.lower(r.join("movies").get("title")))) }                                                           | 'MATCH (n:Person) OPTIONAL MATCH (n)-[:ACTED_IN]->(a0:Movie) WITH n, min(toLower(a0.title)) AS o0 RETURN n ORDER BY o0 ASC'
        'distinct projection'  | { q, r -> q.select(r.get("name")).distinct(true) }                                                                                         | 'MATCH (n:Person) RETURN DISTINCT n.name AS name'
        'projection with join' | { q, r -> q.select(r.get("name")).where(cb.equal(r.join("movies").get("title"), "Matrix")) }                                               | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WHERE a0.title = $p0 WITH DISTINCT n RETURN n.name AS name'
        'joined projection'    | { q, r -> q.select(r.join("movies").get("title")) }                                                                                        | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) RETURN a0.title AS movies_title'
        'root and joined'      | { q, r -> q.multiselect(r.get("name"), r.join("movies").get("title"), r.join("movies").get("released")) }                                  | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) RETURN n.name AS name, a0.title AS movies_title, a0.released AS movies_released'
        'aliased joined'       | { q, r -> q.multiselect(r.get("name"), r.join("movies").get("title").alias("title")) }                                                    | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) RETURN n.name AS name, a0.title AS title'
        'compound selection'   | { q, r -> q.multiselect(r.get("name").alias("n"), r.get("age"), cb.count(r).alias("total")) }                                              | 'MATCH (n:Person) RETURN n.name AS n, n.age AS age, count(n) AS total'
        'id selection'         | { q, r -> q.select(r.id()) }                                                                                                               | 'MATCH (n:Person) RETURN id(n) AS id'
        'sum'                  | { q, r -> q.select(cb.sum(r.get("age"), 1)) }                                                                                              | 'MATCH (n:Person) RETURN (n.age + $p0) AS result'
        'product and quotient' | { q, r -> q.select(cb.quot(cb.prod(r.get("age"), 2), 3)) }                                                                                 | 'MATCH (n:Person) RETURN ((n.age * $p0) / $p1) AS result'
        'difference'           | { q, r -> q.select(cb.diff(r.get("age"), 1)) }                                                                                             | 'MATCH (n:Person) RETURN (n.age - $p0) AS result'
        'concat'               | { q, r -> q.select(cb.concat(r.get("name"), "!")) }                                                                                        | 'MATCH (n:Person) RETURN (n.name + $p0) AS result'
        'function'             | { q, r -> q.select(cb.function("toUpper", String, r.get("name"))) }                                                                        | 'MATCH (n:Person) RETURN toUpper(n.name) AS result'
        'function arguments'   | { q, r -> q.select(cb.function("coalesce", String, r.get("name"), cb.literal("x"))) }                                                      | 'MATCH (n:Person) RETURN coalesce(n.name, $p0) AS result'
        'upper, lower, length' | { q, r -> q.select(cb.upper(r.get("name"))).where(cb.equal(cb.length(cb.lower(r.get("name"))), 3)) }                                      | 'MATCH (n:Person) WHERE size(toLower(n.name)) = $p0 RETURN toUpper(n.name) AS result'
        'count distinct'       | { q, r -> q.select(cb.countDistinct(r.get("name"))) }                                                                                      | 'MATCH (n:Person) RETURN count(DISTINCT n.name) AS result'
        'count with join'      | { q, r -> q.select(cb.count(r)).where(cb.equal(r.join("movies").get("title"), "Matrix")) }                                                 | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WHERE a0.title = $p0 WITH DISTINCT n RETURN count(DISTINCT n) AS result'
        'current date'         | { q, r -> q.where(cb.lessThan(r.get("name"), cb.currentDate())) }                                                                          | 'MATCH (n:Person) WHERE n.name < date() RETURN n'
        'current time'         | { q, r -> q.where(cb.lessThan(r.get("name"), cb.currentTime())) }                                                                          | 'MATCH (n:Person) WHERE n.name < localtime() RETURN n'
        'current timestamp'    | { q, r -> q.where(cb.lessThan(r.get("name"), cb.currentTimestamp())) }                                                                     | 'MATCH (n:Person) WHERE n.name < datetime() RETURN n'
        'ignore case order'    | { q, r -> q.orderBy(new DefaultOrder(r.get("name"), true, true), cb.desc(r.get("age"))) }                                                  | 'MATCH (n:Person) RETURN n ORDER BY toLower(n.name) ASC, n.age DESC'
        'null precedence'      | { q, r -> q.orderBy(new DefaultOrder(r.get("name"), true, false, Nulls.FIRST), new DefaultOrder(r.get("age"), false, false, Nulls.LAST)) } | 'MATCH (n:Person) RETURN n ORDER BY CASE WHEN n.name IS NULL THEN 0 ELSE 1 END, n.name ASC, CASE WHEN n.age IS NULL THEN 1 ELSE 0 END, n.age DESC'
        'offset and limit'     | { q, r -> q.offset(5).limit(10) }                                                                                                          | 'MATCH (n:Person) RETURN n SKIP 5 LIMIT 10'
        'empty conjunction'    | { q, r -> q.where(cb.and()) }                                                                                                              | 'MATCH (n:Person) RETURN n'
        'related'              | { q, r -> q.where(GraphCriteria.related(r, "movies")) }                                                                                    | 'MATCH (n:Person) WHERE (n)-[:ACTED_IN]->(:Movie) RETURN n'
        'not related'          | { q, r -> q.where(cb.not(GraphCriteria.related(r, "movies"))) }                                                                            | 'MATCH (n:Person) WHERE NOT ((n)-[:ACTED_IN]->(:Movie)) RETURN n'
        'related to'           | { q, r -> q.where(GraphCriteria.relatedTo(r, "movies", cb.literal("Matrix"))) }                                                            | 'MATCH (n:Person) WHERE (n)-[:ACTED_IN]->(:Movie {title: $p0}) RETURN n'
        'connected'            | { q, r -> q.where(GraphCriteria.connected(r, "movies", cb.literal("Matrix"), 3)) }                                                         | 'MATCH (n:Person) WHERE (n)-[:ACTED_IN*1..$__pathDepth3]->(:Movie {title: $p0}) RETURN n'
        'connected by any'     | { q, r -> q.where(GraphCriteria.connected(r, Person, cb.literal(42L), 2)) }                                                               | 'MATCH (n:Person) WHERE EXISTS { MATCH (n)-[*1..$__pathDepth2]-(m0:Person) WHERE id(m0) = $p0 } RETURN n'
        'connected to entity'  | { q, r -> q.where(GraphCriteria.connected(r, Movie, cb.literal("Matrix"), 2)) }                                                          | 'MATCH (n:Person) WHERE (n)-[*1..$__pathDepth2]-(:Movie {title: $p0}) RETURN n'
        'connected by any once'| { q, r -> q.where(GraphCriteria.connected(r, Movie, cb.literal("Matrix"), 1)) }                                                          | 'MATCH (n:Person) WHERE (n)-[]-(:Movie {title: $p0}) RETURN n'
        'related and property' | { q, r -> q.where(cb.and(GraphCriteria.related(r, "movies"), cb.equal(r.get("name"), "Keanu"))) }                                        | 'MATCH (n:Person) WHERE ((n)-[:ACTED_IN]->(:Movie) AND n.name = $p0) RETURN n'
        'dynamic property'     | { q, r -> q.where(cb.isTrue(GraphCriteria.dynamic(r, "goesInPatch", Boolean))) }                                                           | 'MATCH (n:Person) WHERE n.goesInPatch = true RETURN n'
        'dynamic comparison'   | { q, r -> q.where(cb.greaterThan(GraphCriteria.dynamic(r, "legs", Integer), 2)) }                                                          | 'MATCH (n:Person) WHERE n.legs > $p0 RETURN n'
        'dynamic selection'    | { q, r -> q.select(GraphCriteria.dynamic(r, "nick name", String)) }                                                                        | 'MATCH (n:Person) RETURN n.`nick name` AS `nick name`'
        'single conjunction'   | { q, r -> q.where(cb.and(cb.equal(r.get("name"), "a"))) }                                                                                  | 'MATCH (n:Person) WHERE n.name = $p0 RETURN n'
        'disjunction'          | { q, r -> q.where(cb.or(cb.equal(r.get("name"), "a"), cb.isTrue(r.get("active")))) }                                                       | 'MATCH (n:Person) WHERE (n.name = $p0 OR n.active = true) RETURN n'
        'negation'             | { q, r -> q.where(cb.not(cb.equal(r.get("name"), "a"))) }                                                                                  | 'MATCH (n:Person) WHERE NOT (n.name = $p0) RETURN n'
        'in expressions'       | { q, r -> q.where(r.get("name").in(cb.literal("a"), cb.literal("b"))) }                                                                    | 'MATCH (n:Person) WHERE n.name IN [$p0, $p1] RETURN n'
        'in values'            | { q, r -> q.where(r.get("status").in(Person.Status.ACTIVE, Person.Status.RETIRED)) }                                                       | 'MATCH (n:Person) WHERE n.status IN [$p0, $p1] RETURN n'
        'not in'               | { q, r -> q.where(cb.not(r.get("age").in(1, 2))) }                                                                                         | 'MATCH (n:Person) WHERE NOT (n.age IN [$p0, $p1]) RETURN n'
        'between'              | { q, r -> q.where(cb.between(r.get("age"), 18, 65)) }                                                                                      | 'MATCH (n:Person) WHERE (n.age >= $p0 AND n.age <= $p1) RETURN n'
        'not between'          | { q, r -> q.where(cb.not(cb.between(r.get("age"), 18, 65))) }                                                                              | 'MATCH (n:Person) WHERE NOT ((n.age >= $p0 AND n.age <= $p1)) RETURN n'
        'is false'             | { q, r -> q.where(cb.isFalse(r.get("active"))) }                                                                                           | 'MATCH (n:Person) WHERE n.active = false RETURN n'
        'boolean property'     | { q, r -> q.where(cb.and(r.get("active"), cb.equal(r.get("name"), "a"))) }                                                                 | 'MATCH (n:Person) WHERE (n.active = true AND n.name = $p0) RETURN n'
        'id equals'            | { q, r -> q.where(cb.equal(r.id(), 1L)) }                                                                                                  | 'MATCH (n:Person) WHERE id(n) = $p0 RETURN n'
        'association equals'   | { q, r -> q.where(cb.equal(r.get("movies"), "Matrix")) }                                                                                   | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WHERE a0.title = $p0 WITH DISTINCT n RETURN n'
        'inner join projection' | { q, r -> r.join("movies", Join.Type.INNER); q.select(r.get("name")) }                                                                      | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WITH DISTINCT n RETURN n.name AS name'
        'inner join count'     | { q, r -> r.join("movies", Join.Type.INNER); q.select(cb.count(r)) }                                                                        | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WITH DISTINCT n RETURN count(n) AS result'
        'inner join sum'       | { q, r -> r.join("movies", Join.Type.INNER); q.select(cb.sum(r.get("age"))) }                                                               | 'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WITH DISTINCT n RETURN sum(n.age) AS result'
        'left join count'      | { q, r -> r.join("movies", Join.Type.LEFT); q.select(cb.count(r)) }                                                                         | 'MATCH (n:Person) RETURN count(n) AS result'
        'fetch join'           | { q, r -> r.join("movies", Join.Type.FETCH); q.select(r) }                                                                                 | 'MATCH (n:Person) OPTIONAL MATCH (n)-[:ACTED_IN]->(j0:Movie) WITH n, collect(DISTINCT j0) AS j_movies RETURN n, j_movies'
    }

    void "test update and delete with a relationship criterion"() {
        expect:
        update { u, r -> u.set("name", "Neo").where(cb.equal(r.join("movies").get("title"), "Matrix")) } ==
            'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WHERE a0.title = $p0 WITH DISTINCT n SET n.name = $p1 RETURN count(*)'
        delete { d, r -> d.where(cb.equal(r.join("movies").get("title"), "Matrix")) } ==
            'MATCH (n:Person), (n)-[:ACTED_IN]->(a0:Movie) WHERE a0.title = $p0 WITH DISTINCT n DETACH DELETE n RETURN count(*)'
    }

    void "test a distinct projection cannot sort by a value it does not return"() {
        when:
        select { q, r -> q.select(r.get("name")).distinct(true).orderBy(cb.asc(r.get("age"))) }

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('can only be ordered by a returned value')
    }

    @Unroll
    void "test a distinct projection sorts by #description"() {
        expect:
        select(definition) == query

        where:
        description              | definition                                                                                                                 | query
        'a returned expression'  | { q, r -> q.select(r.get("name")).distinct(true).orderBy(cb.asc(r.get("name"))) }                                         | 'MATCH (n:Person) RETURN DISTINCT n.name AS name ORDER BY n.name ASC'
        'the lower case of one'  | { q, r -> q.select(r.get("name")).distinct(true).orderBy(new DefaultOrder(r.get("name"), true, true)) }                   | 'MATCH (n:Person) RETURN DISTINCT n.name AS name ORDER BY toLower(name) ASC'
        'an aliased expression'  | { q, r -> q.multiselect(r.get("name").alias("label"), r.get("age")).distinct(true).orderBy(new DefaultOrder(r.get("name"), false, true)) } | 'MATCH (n:Person) RETURN DISTINCT n.name AS label, n.age AS age ORDER BY toLower(label) DESC'
    }

    @Unroll
    void "test a distinct projection cannot sort by #description"() {
        when:
        select(definition)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('can only be ordered by a returned value')

        where:
        description                     | definition
        'the argument of an aggregate'  | { q, r -> q.select(cb.count(r.get("name"))).distinct(true).orderBy(cb.asc(r.get("name"))) }
        'the lower case of another'     | { q, r -> q.select(r.get("name")).distinct(true).orderBy(new DefaultOrder(r.get("age"), true, true)) }
    }

    @Unroll
    void "test function name #name is rejected"() {
        when:
        select { q, r -> q.select(cb.function(name, String, r.get("name"))) }

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'Invalid function name: ' + name

        where:
        name << ['toUpper(n.name) RETURN 1 //', 'a b', '1abc', 'apoc..join', '']
    }

    void "test a namespaced function name is accepted"() {
        expect:
        select { q, r -> q.select(cb.function("apoc.text.capitalize", String, r.get("name"))) } == 'MATCH (n:Person) RETURN apoc.text.capitalize(n.name) AS result'
    }

    void "test a temporal literal is quoted"() {
        expect:
        CypherTemporals.literal(new QuotedTemporal()) == "'it\\'s'"
    }

    @Unroll
    void "test a #kind path query with endpoints #endpoints keeps its ends apart: #apart"() {
        given:
        def person = new TestEntityRegistry().getEntity(Person)
        def start = endpoints.contains('start') ? cb.parameter(String) : null
        def end = endpoints.contains('end') ? cb.parameter(String) : null
        def definition = new io.micronaut.data.graph.model.query.PathQueryDefinition(person, kind, io.micronaut.data.graph.model.query.PathQueryDefinition.Result.ELEMENTS,
            [], io.micronaut.data.graph.annotation.Direction.OUTGOING, 3, false, start, end, null, null, null, false, false)

        expect:
        new CypherQueryBuilder().buildPathQuery(definition).query.contains('s <> e') == apart

        where:
        kind                                                                      | endpoints        | apart
        io.micronaut.data.graph.model.query.PathQueryDefinition.Kind.SHORTEST     | ['start', 'end'] | true
        io.micronaut.data.graph.model.query.PathQueryDefinition.Kind.SHORTEST     | ['start']        | true
        io.micronaut.data.graph.model.query.PathQueryDefinition.Kind.SHORTEST     | []               | true
        io.micronaut.data.graph.model.query.PathQueryDefinition.Kind.ALL_SHORTEST | ['end']          | true
        io.micronaut.data.graph.model.query.PathQueryDefinition.Kind.ALL          | ['start']        | false
    }

    void "test updating a missing property fails"() {
        when:
        update { u, r -> u.set("missing", "x") }

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'Cannot update non-existent property: missing'
    }

    void "test LIKE is matched as a regular expression"() {
        when: "the pattern is a runtime literal"
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        query.where(cb.like(root.get("name"), "K_e%.%", '\\' as char))
        def result = build(query)

        then: "the regular expression is bound in its place"
        result.query == "MATCH (n:Person) WHERE n.name =~ ('(?s)' + \$p0) RETURN n"
        result.parameterBindings[0].value == '^K.e(?>.*?\\.).*$'
        result.parameterBindings[0].converterClassName == null

        when: "the pattern is a method argument"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(cb.not(cb.like(root.get("name"), cb.parameter(String))))
        result = build(query)

        then: "the pattern is converted when it is bound"
        result.query == "MATCH (n:Person) WHERE NOT (n.name =~ ('(?s)' + \$p0)) RETURN n"
        result.parameterBindings[0].converterClassName == LikePatternConverter.name

        when: "the pattern is a build time literal"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(new LikePredicate(root.get("name"), new LiteralExpression<>("50\\%_"), new LiteralExpression<>('\\' as char), false, true))
        result = build(query)

        then: "the regular expression is part of the query"
        result.query == "MATCH (n:Person) WHERE n.name =~ '(?siu)^50%.\$' RETURN n"
        result.parameterBindings.empty

        when: "the escape character is a string literal"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(new LikePredicate(root.get("name"), new LiteralExpression<>("a!%b"), new LiteralExpression<>("!"), false, false))
        result = build(query)

        then:
        result.query == "MATCH (n:Person) WHERE n.name =~ '(?s)^a%b\$' RETURN n"

        when: "a build time literal declares no escape character"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(new LikePredicate(root.get("name"), new LiteralExpression<>("50\\%_"), null, false, false))
        result = build(query)

        then: "it is the same one as for a method argument"
        result.query == "MATCH (n:Person) WHERE n.name =~ '(?s)^50%.\$' RETURN n"

        when: "a runtime literal declares no escape character"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(cb.like(root.get("name"), "50\\%_"))
        result = build(query)

        then:
        result.parameterBindings[0].value == '^50%.$'

        when: "the escape character is not a literal"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(cb.like(root.get("name"), cb.parameter(String), cb.parameter(Character)))
        build(query)

        then:
        def nonLiteral = thrown(UnsupportedOperationException)
        nonLiteral.message.contains("must be a literal")

        when: "a method argument is combined with another escape character"
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(cb.like(root.get("name"), cb.parameter(String), '!' as char))
        build(query)

        then:
        def e = thrown(UnsupportedOperationException)
        e.message.contains("uses the escape character")

        expect:
        LikePatternConverter.toRegex('a%b_c', null) == '^a.*b.c$'
        LikePatternConverter.toRegex('%a%%b_%c', null) == '^(?>.*?a)(?>.*?b.).*c$'
        LikePatternConverter.toRegex('%%', null) == '^.*$'
        LikePatternConverter.toPosixRegex('%a%%b_%c', null) == '^.*a.*b..*c$'
        new PosixLikePatternConverter().convertToPersistedValue('a\\%%', null) == '^a%.*$'
        LikePatternConverter.toRegex('100!%', '!' as char) == '^100%$'
        LikePatternConverter.toRegex('(a.b)*[c]', null) == '^\\(a\\.b\\)\\*\\[c\\]$'
        new LikePatternConverter().convertToPersistedValue('\\_%', null) == '^_.*$'
        new LikePatternConverter().convertToPersistedValue(null, null) == null
        new LikePatternConverter().convertToEntityValue('^a$', null) == '^a$'
    }

    void "test LIKE #pattern on #value is #expected"() {
        expect:
        java.util.regex.Pattern.compile('(?s)' + LikePatternConverter.toRegex(pattern, null)).matcher(value).matches() == expected
        java.util.regex.Pattern.compile('(?s)' + LikePatternConverter.toPosixRegex(pattern, null)).matcher(value).matches() == expected

        where:
        pattern     | value          | expected
        'a%b'       | 'ab'           | true
        'a%b'       | 'a\nb'         | true
        '%ab%ab%'   | 'xabyab'       | true
        '%ab%ab%'   | 'xaby'         | false
        '%aa%aab'   | 'aaaab'        | true
        '%a_c%c'    | 'abcabc'       | true
        '%a%b'      | 'ab_b'         | true
        '%a%b'      | 'abc'          | false
        '_%'        | ''             | false
        '%%'        | ''             | true
    }

    void "test a LIKE pattern with many wildcards does not backtrack"() {
        given:
        def regex = java.util.regex.Pattern.compile('(?s)' + LikePatternConverter.toRegex('%a%a%a%a%a%a%a%b', null))
        def value = 'a' * 100_000

        when:
        long start = System.nanoTime()
        boolean matches = regex.matcher(value).matches()

        then:
        !matches
        System.nanoTime() - start < 5_000_000_000L
    }

    void "test the binding of a LIKE pattern delegates everything but its value and converter"() {
        given:
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        query.where(cb.like(root.get("name"), cb.parameter(String)))
        def binding = build(query).parameterBindings[0]

        expect:
        binding.name == 'p0'
        binding.key != null
        binding.dataType != null
        binding.jsonDataType != null
        binding.parameterIndex == -1
        binding.parameterBindingPath == null
        binding.propertyPath == ['name']
        !binding.autoPopulated
        !binding.requiresPreviousPopulatedValue
        !binding.expandable
        !binding.expression
        binding.role == null
        binding.tableAlias == null
        binding.value == null
        binding.converterClassName == LikePatternConverter.name
    }

    void "test AGE matches a case-insensitive LIKE without the flag PostgreSQL rejects"() {
        given:
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        query.where(new LikePredicate(root.get("name"), new LiteralExpression<>("a%"), null, false, true))

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, new AgeCypherQueryBuilder()).query.contains("(?si)^a.*")
    }

    void "test the function names of Jakarta Data expressions are translated to Cypher"() {
        when:
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        query.where(cb.equal(cb.function("LENGTH", Integer, root.get("name")), 2))
        def length = build(query)
        query = cb.createQuery(Person)
        root = query.from(Person)
        query.where(cb.equal(cb.function("CONCAT", String, root.get("name"), cb.literal("x")), "ax"))
        def concat = build(query)

        then:
        length.query == 'MATCH (n:Person) WHERE size(n.name) = $p0 RETURN n'
        concat.query == 'MATCH (n:Person) WHERE (n.name + $p0) = $p1 RETURN n'
    }

    void "test subqueries are rejected"() {
        when:
        select { q, r ->
            def subquery = q.subquery(String)
            subquery.select(subquery.from(Movie).get("title"))
            q.where(cb.exists(subquery))
        }

        then:
        def e = thrown(UnsupportedOperationException)
        e.message == 'Subqueries are not supported by graph repositories'
    }

    void "test literals"() {
        given:
        def builder = new CypherQueryBuilder()

        expect:
        builder.asLiteral(null) == 'null'
        builder.asLiteral(42) == '42'
        builder.asLiteral(true) == 'true'
        builder.asLiteral(Person.Status.ACTIVE) == "'ACTIVE'"
        builder.asLiteral(["a", 1]) == "['a', 1]"
        builder.asLiteral("it's a \\ path") == "'it\\'s a \\\\ path'"
        builder.asLiteral(LocalDate.of(2024, 1, 31)) == "date('2024-01-31')"
        builder.asLiteral(LocalDateTime.of(2024, 1, 31, 10, 15, 30)) == "localdatetime('2024-01-31T10:15:30')"
        builder.asLiteral(LocalTime.of(10, 15, 30)) == "localtime('10:15:30')"
        builder.asLiteral(OffsetTime.of(10, 15, 30, 0, ZoneOffset.ofHours(1))) == "time('10:15:30+01:00')"
        builder.asLiteral(ZonedDateTime.of(2024, 1, 31, 10, 15, 30, 0, ZoneId.of("Europe/London"))) == "datetime('2024-01-31T10:15:30Z[Europe/London]')"
        builder.asLiteral(OffsetDateTime.of(2024, 1, 31, 10, 15, 30, 0, ZoneOffset.ofHours(2))) == "datetime('2024-01-31T10:15:30+02:00')"
        builder.asLiteral(Instant.parse("2024-01-31T10:15:30Z")) == "datetime('2024-01-31T10:15:30Z')"
        builder.asLiteral(Duration.ofMinutes(90)) == "duration('PT1H30M')"
        builder.asLiteral(Period.ofMonths(14)) == "duration('P14M')"
        builder.asLiteral(YearMonth.of(2024, 1)) == "'2024-01'"
        builder.asLiteral([LocalDate.of(2024, 1, 31)]) == "[date('2024-01-31')]"
        builder.asLiteral(UUID.fromString("123e4567-e89b-12d3-a456-426614174000")) == "'123e4567-e89b-12d3-a456-426614174000'"
        builder.buildLimitAndOffset(0, 0) == ''
        builder.buildInsert(AnnotationMetadata.EMPTY_METADATA, null) == null
    }

    void "test versioned writes lock the node and then match the version the entity was read with"() {
        given:
        def note = new TestEntityRegistry().getEntity(Note)
        def builder = new CypherQueryBuilder()

        expect:
        builder.buildUpdateVersionedNodeQuery(note, ["code", "text", "version"]) ==
            'MATCH (n:Note) WHERE n.code = $id SET n.__lock = true REMOVE n.__lock WITH n WHERE n.version = $version SET n.code = $v0, n.text = $v1, n.version = $v2 RETURN n.code AS id'
        builder.buildDeleteVersionedNodeQuery(note) ==
            'MATCH (n:Note) WHERE n.code = $id SET n.__lock = true REMOVE n.__lock WITH n WHERE n.version = $version DETACH DELETE n RETURN count(*) AS result'
        new AgeCypherQueryBuilder().buildDeleteVersionedNodeQuery(note).contains('n.version = $version')

        when:
        builder.buildDeleteVersionedNodeQuery(new TestEntityRegistry().getEntity(Movie))

        then:
        thrown(IllegalArgumentException)
    }

    void "test an insert with an assigned identifier creates the node only when none has the identifier"() {
        given:
        def note = new TestEntityRegistry().getEntity(Note)

        expect:
        new CypherQueryBuilder().buildInsertNodeQuery(note, ["text", "version"]) ==
            'OPTIONAL MATCH (existing:Note) WHERE existing.code = $id WITH count(existing) AS found WHERE found = 0 CREATE (n:Note {code: $id}) SET n.text = $v0, n.version = $v1 RETURN n.code AS id'
        new AgeCypherQueryBuilder().buildInsertNodeQuery(note, ["text", "version"]).contains('CREATE (n:Note {code: $id})')
    }

    void "test index statements"() {
        given:
        def registry = new TestEntityRegistry()
        def note = registry.getEntity(Note)

        expect: "an assigned identifier is unique and declared indexes follow"
        new CypherQueryBuilder().buildCreateIndexStatements(note) == [
            'CREATE CONSTRAINT Note_code_unique IF NOT EXISTS FOR (n:Note) REQUIRE n.code IS UNIQUE',
            'CREATE INDEX Note_text_index IF NOT EXISTS FOR (n:Note) ON (n.text)'
        ]
        new AgeCypherQueryBuilder().buildCreateIndexStatements(note).drop(1) == [
            'DO $do$ BEGIN BEGIN CREATE UNIQUE INDEX IF NOT EXISTS "Note_code_unique" ON "$__graph"."Note" (ag_catalog.agtype_access_operator(properties, \'"code"\'::agtype));'
                + ' EXCEPTION WHEN OTHERS THEN IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_indexes WHERE schemaname = \'$__graph\' AND indexname = \'Note_code_unique\') THEN RAISE; END IF; END; END $do$',
            'DO $do$ BEGIN BEGIN CREATE INDEX IF NOT EXISTS "Note_text_index" ON "$__graph"."Note" (ag_catalog.agtype_access_operator(properties, \'"text"\'::agtype));'
                + ' EXCEPTION WHEN OTHERS THEN IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_indexes WHERE schemaname = \'$__graph\' AND indexname = \'Note_text_index\') THEN RAISE; END IF; END; END $do$'
        ]
        new AgeCypherQueryBuilder().buildCreateIndexStatements(note)[0].contains('create_vlabel(\'$__graph\', \'Note\')')

        and: "a node with a generated identifier and no indexes has none"
        new CypherQueryBuilder().buildCreateIndexStatements(registry.getEntity(Person)).isEmpty()
        new AgeCypherQueryBuilder().buildCreateIndexStatements(registry.getEntity(Person)).isEmpty()
    }

    void "test batched node writes"() {
        given:
        def registry = new TestEntityRegistry()
        def builder = new CypherQueryBuilder()

        expect:
        builder.supportsBatchNodeWrites()
        new AgeCypherQueryBuilder().supportsBatchNodeWrites()
        new AgeCypherQueryBuilder().buildWriteNodesQuery(registry.getEntity(Note), ['code', 'text'], true, false)
            .contains('MERGE (n:Note {code: row.id}) SET n.code = row.properties.code, n.text = row.properties.text RETURN')
        builder.buildWriteNodesQuery(registry.getEntity(Person), ['name'], false, false) ==
            'UNWIND $rows AS row CREATE (n:Person) SET n += row.properties RETURN row.position AS position, id(n) AS id'
        builder.buildWriteNodesQuery(registry.getEntity(Person), ['name'], true, false) ==
            'UNWIND $rows AS row MATCH (n:Person) WHERE id(n) = row.id SET n += row.properties RETURN row.position AS position, id(n) AS id'
        builder.buildWriteNodesQuery(registry.getEntity(Note), ['code', 'text'], true, false) ==
            'UNWIND $rows AS row MERGE (n:Note {code: row.id}) SET n += row.properties RETURN row.position AS position, n.code AS id'
        builder.buildWriteNodesQuery(registry.getEntity(Note), ['code', 'text'], true, true) ==
            'UNWIND $rows AS row MATCH (n:Note) WHERE n.code = row.id SET n.__lock = true REMOVE n.__lock' +
            ' WITH collect(CASE WHEN n.version = row.version THEN {node: n, row: row} END) AS matched WHERE size(matched) = size($rows)' +
            ' UNWIND matched AS current WITH current.node AS n, current.row AS row SET n += row.properties RETURN row.position AS position, n.code AS id'
        builder.buildInsertNodesQuery(registry.getEntity(Note), ['text']) ==
            'OPTIONAL MATCH (existing:Note) WHERE existing.code IN [row IN $rows | row.id] WITH count(existing) AS found WHERE found = 0' +
            ' UNWIND $rows AS row CREATE (n:Note {code: row.id}) SET n += row.properties RETURN row.position AS position, n.code AS id'
    }

    void "test batched link writes"() {
        given:
        def registry = new TestEntityRegistry()
        def person = registry.getEntity(Person)
        def movie = registry.getEntity(Movie)
        def movies = person.getPropertyByName("movies") as RuntimeAssociation
        def nodes = 'UNWIND $rows AS row MATCH (a:Person), (b:Movie) WHERE id(a) = row.from AND b.title = row.to'

        expect:
        new CypherQueryBuilder().supportsBatchedLinks()
        new AgeCypherQueryBuilder().supportsBatchedLinks()
        new CypherQueryBuilder().buildLinksQuery(movies, person, movie, [], null) ==
            nodes + ' MERGE (a)-[r:ACTED_IN]->(b) RETURN row.position AS position, null AS id'
        new CypherQueryBuilder().buildLinksQuery(movies, person, movie, ['roles', 'since'], person.getPropertyByName('id')) ==
            nodes + ' MERGE (a)-[r:ACTED_IN]->(b) SET r += row.properties RETURN row.position AS position, id(r) AS id'
        new AgeCypherQueryBuilder().buildLinksQuery(movies, person, movie, ['roles'], null).contains(
            nodes + ' OPTIONAL MATCH (a)-[existing:ACTED_IN]->(b) WITH row, a, b, existing WHERE existing IS NULL CREATE (a)-[r:ACTED_IN]->(b)'
                + ' SET r.roles = row.properties.roles RETURN row.position AS position, null AS id UNION '
                + nodes + ' MATCH (a)-[r:ACTED_IN]->(b) SET r.roles = row.properties.roles RETURN row.position AS position, null AS id')
        new AgeCypherQueryBuilder().buildLinksQuery(movies, person, movie, [], null).endsWith('AS ("position" ag_catalog.agtype, "id" ag_catalog.agtype)')
    }

    private String select(Closure<?> definition) {
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)
        return build(query).query
    }

    void "replacing a relationship entity deletes one that has no identifier: #association"() {
        given:
        def contractor = new TestEntityRegistry().getEntity(Contractor)
        def property = contractor.getPropertyByName(association)
        def target = GraphEntities.targetNodeEntity(property)

        expect:
        new CypherQueryBuilder().buildUnlinkOtherRelationshipsQuery(property, contractor, target, property.associatedEntity.identity) == query

        where:
        association  | query
        'contract'   | 'MATCH (a:Contractor)-[r:CONTRACTED_BY]->(b:Company) WHERE a.name = $from AND (b.name <> $to OR r.`number` <> $id OR r.`number` IS NULL) DELETE r RETURN count(*) AS result'
        'employment' | 'MATCH (a:Contractor)-[r:EMPLOYED_BY]->(b:Company) WHERE a.name = $from AND (b.name <> $to OR id(r) <> $id) DELETE r RETURN count(*) AS result'
    }

    private String update(Closure<?> definition) {
        def query = cb.createCriteriaUpdate(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)
        return build(query).query
    }

    private String delete(Closure<?> definition) {
        def query = cb.createCriteriaDelete(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)
        return build(query).query
    }

    private QueryResult build(def query) {
        return ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, new CypherQueryBuilder())
    }

    void "test graph criteria on Apache AGE #description"() {
        given:
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, new AgeCypherQueryBuilder()).query.contains(fragment)

        where:
        description  | definition                                                                         | fragment
        'related'    | { q, r -> q.where(GraphCriteria.related(r, "movies")) }                           | 'WHERE EXISTS((n)-[:ACTED_IN]->(:Movie))'
        'related to' | { q, r -> q.where(GraphCriteria.relatedTo(r, "movies", cb.literal("Matrix"))) }  | 'WHERE EXISTS((n)-[:ACTED_IN]->(:Movie {title: $p0}))'
        'any type'   | { q, r -> q.where(GraphCriteria.connected(r, Movie, cb.literal("Matrix"), 1)) }  | 'WHERE EXISTS((n)-[]-(:Movie {title: $p0}))'
    }

    void "test graph criteria Apache AGE cannot render are rejected: #description"() {
        given:
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)

        when:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, new AgeCypherQueryBuilder())

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains(message)

        where:
        description             | definition                                                                      | message
        'a chain'               | { q, r -> q.where(GraphCriteria.connected(r, "movies", cb.literal("Matrix"), 3)) } | 'cannot test for a chain of relationships'
        'a database identifier' | { q, r -> q.where(GraphCriteria.connected(r, Person, cb.literal(42L), 2)) }     | 'cannot match a related node by its database identifier'
    }

    void "test graph criteria check their arguments"() {
        given:
        PersistentEntityRoot root = cb.createQuery(Person).from(Person)

        when:
        GraphCriteria.connected(root, "movies", cb.literal("Matrix"), 0)

        then:
        def depth = thrown(IllegalArgumentException)
        depth.message.contains("at least 1")

        when:
        new RelatedPredicate<>(root, null, null, null, 1)

        then:
        def target = thrown(IllegalArgumentException)
        target.message.contains("needs a target node")

        when: "relationships of any type do not say which entity the far node is"
        new RelatedPredicate<>(root, null, null, cb.literal(42L), 2)

        then:
        def anyType = thrown(IllegalArgumentException)
        anyType.message.contains("needs the entity of the node at the far end")

        when:
        new RelatedPredicate<>(root, "movies", Movie, cb.literal("Matrix"), 1)

        then:
        def both = thrown(IllegalArgumentException)
        both.message.contains("gives the entity of the node at the far end")

        when:
        GraphCriteria.connected(root, (String) null, cb.literal(42L), 2)

        then:
        def noRelationship = thrown(IllegalArgumentException)
        noRelationship.message.contains("connected(root, targetType, target, maxDepth)")

        when:
        GraphCriteria.connected(root, (Class) null, cb.literal(42L), 2)

        then:
        def noType = thrown(IllegalArgumentException)
        noType.message.contains("needs the entity of the node at the far end")

        when:
        GraphCriteria.related(Mock(Root), "movies")

        then:
        def plain = thrown(IllegalArgumentException)
        plain.message.contains("root of a Micronaut Data query")

        when:
        GraphCriteria.related(root, "movies").visitPredicate(Mock(PredicateVisitor))

        then:
        def predicate = thrown(UnsupportedOperationException)
        predicate.message.contains("graph repositories")

        when:
        GraphCriteria.dynamic(root, "legs", Integer).visitExpression(Mock(ExpressionVisitor))

        then:
        def expression = thrown(UnsupportedOperationException)
        expression.message.contains("graph repositories")

        expect:
        GraphCriteria.related(root, "movies").toString() == 'RelatedPredicate{relationship=movies, targetType=null, target=null, maxDepth=1}'
        ((RelatedPredicate) GraphCriteria.connected(root, Movie, cb.literal("Matrix"), 2)).targetType == Movie
        GraphCriteria.dynamic(root, "legs", Integer).toString() == 'DynamicPropertyExpression{name=legs}'
        ((RelatedPredicate) GraphCriteria.related(root, "movies")).root == root
        ((DynamicPropertyExpression) GraphCriteria.dynamic(root, "legs", Integer)).root == root
    }

    private static final class TestEntityRegistry implements RuntimeEntityRegistry {
        private final Map<Class<?>, RuntimePersistentEntity<?>> entities = [:]

        @Override
        EntityEventListener<Object> getEntityEventListener() {
            throw new IllegalStateException()
        }

        @Override
        Object autoPopulateRuntimeProperty(RuntimePersistentProperty<?> persistentProperty, Object previousValue) {
            throw new IllegalStateException()
        }

        @Override
        <T> RuntimePersistentEntity<T> getEntity(Class<T> type) {
            RuntimeEntityRegistry registry = this
            return (RuntimePersistentEntity<T>) entities.computeIfAbsent(type, { Class entityType ->
                new RuntimePersistentEntity<Object>(entityType) {
                    @Override
                    protected RuntimePersistentEntity<Object> getEntity(Class<Object> nestedType) {
                        return registry.getEntity(nestedType)
                    }
                }
            })
        }

        @Override
        <T> RuntimePersistentEntity<T> newEntity(Class<T> type) {
            throw new IllegalStateException()
        }

        @Override
        ApplicationContext getApplicationContext() {
            throw new IllegalStateException()
        }
    }
}

/**
 * A temporal value whose text holds a quote.
 */
class QuotedTemporal implements java.time.temporal.Temporal {
    @Override
    boolean isSupported(java.time.temporal.TemporalUnit unit) { false }

    @Override
    java.time.temporal.Temporal with(java.time.temporal.TemporalField field, long newValue) { this }

    @Override
    java.time.temporal.Temporal plus(long amountToAdd, java.time.temporal.TemporalUnit unit) { this }

    @Override
    long until(java.time.temporal.Temporal endExclusive, java.time.temporal.TemporalUnit unit) { 0 }

    @Override
    boolean isSupported(java.time.temporal.TemporalField field) { false }

    @Override
    long getLong(java.time.temporal.TemporalField field) { 0 }

    @Override
    String toString() { "it's" }
}
