package io.micronaut.data.graph.model.query.builder

import io.micronaut.context.ApplicationContext
import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.data.annotation.Join
import io.micronaut.data.event.EntityEventListener
import io.micronaut.data.graph.annotation.Direction
import io.micronaut.data.graph.annotation.PropertyGraph
import io.micronaut.data.graph.model.query.PathQueryDefinition
import io.micronaut.data.graph.model.criteria.GraphCriteria
import io.micronaut.data.graph.model.query.builder.entities.Chimera
import io.micronaut.data.graph.model.query.builder.entities.Note
import io.micronaut.data.graph.model.query.builder.entities.Person
import io.micronaut.data.graph.model.query.builder.entities.Pet
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaBuilder
import io.micronaut.data.model.jpa.criteria.PersistentEntityCriteriaQueryBuilder
import io.micronaut.data.model.jpa.criteria.PersistentEntityRoot
import io.micronaut.data.model.jpa.criteria.impl.DefaultOrder
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.runtime.RuntimePersistentProperty
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder
import io.micronaut.inject.annotation.MutableAnnotationMetadata
import spock.lang.Shared
import spock.lang.Specification

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/**
 * Checks the SQL/PGQ rendered for queries built with the criteria API and for path queries.
 */
class OracleGraphCriteriaQuerySpec extends Specification {

    @Shared
    TestEntityRegistry registry = new TestEntityRegistry()

    @Shared
    PersistentEntityCriteriaBuilder cb = new RuntimeCriteriaBuilder(registry)

    void "test select #description"() {
        expect:
        select(builder(), definition) == query

        where:
        description | definition | query
        'where' | { q, r -> q.where(cb.and(cb.equal(r.get("name"), "a"), cb.greaterThan(r.get("age"), 3))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (n.name = ? AND n.age > ?) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'or' | { q, r -> q.where(cb.or(cb.isNull(r.get("name")), cb.not(cb.isTrue(r.get("active"))))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (n.name IS NULL OR NOT (n.active = 1)) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'inList' | { q, r -> q.where(r.get("name").in("a", "b")) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (n.name IN (?, ?)) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'between' | { q, r -> q.where(cb.between(r.get("age"), 1, 9)) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE ((n.age BETWEEN ? AND ?)) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'join' | { q, r -> q.where(cb.equal(r.join("movies").get("title"), "Matrix")) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) WHERE (a0.title = ?) COLUMNS (n.id AS "f0")))'''
        'order' | { q, r -> q.orderBy(new DefaultOrder(r.get("name"), true, true), cb.desc(r.get("age"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) ORDER BY LOWER("n__name") ASC, "n__age" DESC'''
        'distinctProj' | { q, r -> q.select(r.get("name")).distinct(true) } | '''SELECT DISTINCT "c0" AS "name" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.name AS "c0"))'''
        'count' | { q, r -> q.select(cb.count(r)) } | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "c0"))'''
        'countDistinct' | { q, r -> q.select(cb.countDistinct(r.get("name"))) } | '''SELECT COUNT(DISTINCT "c0") AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.name AS "c0"))'''
        'max' | { q, r -> q.select(cb.max(r.get("age"))) } | '''SELECT MAX("c0") AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.age AS "c0"))'''
        'upper' | { q, r -> q.select(cb.upper(r.get("name"))) } | '''SELECT UPPER("c0") AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.name AS "c0"))'''
        'sum' | { q, r -> q.select(cb.sum(r.get("age"), 1)) } | '''SELECT "c0" AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS ((n.age + ?) AS "c0"))'''
        'fn' | { q, r -> q.select(cb.function("NVL", String, r.get("name"), cb.literal("x"))) } | '''SELECT "c0" AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (NVL(n.name, ?) AS "c0"))'''
        'multi' | { q, r -> q.multiselect(r.get("name").alias("n"), r.get("age")) } | '''SELECT "c0" AS "n", "c1" AS "age" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.name AS "c0", n.age AS "c1"))'''
        'limit' | { q, r -> q.offset(2).limit(5) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) OFFSET 2 ROWS FETCH NEXT 5 ROWS ONLY'''
        'ignoreCase' | { q, r -> q.where(cb.equal(cb.lower(r.get("name")), "a")) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (LOWER(n.name) = ?) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'notNull' | { q, r -> q.where(cb.isNotNull(r.get("tags"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (n.tags IS NOT NULL) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'like' | { q, r -> q.where(cb.like(r.get("name"), "a%")) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (n.name LIKE ?) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'regex' | { q, r -> q.where(cb.regex(r.get("name"), cb.literal("a.*"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (REGEXP_LIKE(n.name, ?)) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'innerJoin' | { q, r -> r.join("movies", Join.Type.INNER); q.select(r) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "f0")))'''
        'innerJoinCount' | { q, r -> r.join("movies", Join.Type.INNER); q.select(cb.count(r)) } | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "c0")) WHERE "c0" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "f0")))'''
        'innerJoinProjection' | { q, r -> r.join("movies", Join.Type.INNER); q.select(r.get("name")) } | '''SELECT "c0" AS "name" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.name AS "c0", n.id AS "c1")) WHERE "c1" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "f0")))'''
        'negated isNull relationship' | { q, r -> q.where(cb.not(cb.isNull(r.get("movies")))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) WHERE (NOT (a0.title IS NULL)) COLUMNS (n.id AS "f0")))'''
        'isNull relationship' | { q, r -> q.where(cb.isNull(r.get("movies"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" NOT IN (SELECT "r0_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r0_0")))'''
        'negated isNotNull relationship' | { q, r -> q.where(cb.not(cb.isNotNull(r.get("movies")))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" NOT IN (SELECT "r0_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r0_0")))'''
        'isNull identifier' | { q, r -> q.where(cb.isNull(r.join("movies").get("title"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" NOT IN (SELECT "r0_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r0_0")))'''
        'isEmpty identifier' | { q, r -> q.where(cb.isEmptyString(r.join("movies").get("title"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" NOT IN (SELECT "r0_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r0_0")))'''
        'order by relationship property' | { q, r -> q.orderBy(cb.asc(r.join("movies").get("released"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) ORDER BY (SELECT MIN("o0_0") FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (a0.released AS "o0_0", n.id AS "o0_1")) WHERE "o0_1" = "n__ID_") ASC'''
        'order by bound relationship' | { q, r -> q.where(cb.equal(r.join("movies").get("title"), "a")).orderBy(cb.desc(r.join("movies").get("released"))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) WHERE (a0.title = ?) COLUMNS (n.id AS "f0"))) ORDER BY (SELECT MAX("o0_0") FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (a0.released AS "o0_0", n.id AS "o0_1")) WHERE "o0_1" = "n__ID_") DESC'''
        'isNull and name' | { q, r -> q.where(cb.and(cb.equal(r.get("name"), "a"), cb.isNull(r.get("movies")))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (n.name = ?) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" NOT IN (SELECT "r0_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r0_0")))'''
        'join and isNull' | { q, r -> q.where(cb.and(cb.equal(r.join("movies").get("title"), "a"), cb.isNull(r.get("movies")))) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) WHERE "n__ID_" IN (SELECT "f0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) WHERE (a0.title = ?) COLUMNS (n.id AS "f0"))) AND "n__ID_" NOT IN (SELECT "r1_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r1_0")))'''
        'isNull count' | { q, r -> q.select(cb.count(r)).where(cb.isNull(r.get("movies"))) } | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "c0")) WHERE "c0" NOT IN (SELECT "r0_0" FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (n.id AS "r0_0")))'''
        'order by relationship ignoring case' | { q, r -> q.orderBy(new DefaultOrder(r.join("movies").get("title"), true, true)) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags")) ORDER BY (SELECT MIN(LOWER("o0_0")) FROM GRAPH_TABLE (g MATCH (n IS Person), (n) -[IS ACTED_IN]-> (a0 IS Movie) COLUMNS (a0.title AS "o0_0", n.id AS "o0_1")) WHERE "o0_1" = "n__ID_") ASC'''
        'cast' | { q, r -> q.where(cb.equal(r.get("age").cast(String), "3")) } | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE (CAST(n.age AS VARCHAR2(4000)) = ?) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))'''
        'cast selection' | { q, r -> q.select(r.get("age").cast(String)) } | '''SELECT "c0" AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (CAST(n.age AS VARCHAR2(4000)) AS "c0"))'''
        'cast character selection' | { q, r -> q.select(r.get("name").cast(Character)) } | '''SELECT "c0" AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (CAST(n.name AS CHAR(1)) AS "c0"))'''
        'current timestamp selection' | { q, r -> q.select(cb.currentTimestamp()) } | '''SELECT "c0" AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (CURRENT_TIMESTAMP AS "c0"))'''
    }

    void "test the where clause of #description"() {
        expect:
        select(builder(), definition).find(/WHERE \((.*)\) COLUMNS/) { all, clause -> clause } == where

        where:
        description              | definition                                                                                                   | where
        'isTrue'                 | { q, r -> q.where(cb.isTrue(r.get("active"))) }                                                              | 'n.active = 1'
        'isFalse'                | { q, r -> q.where(cb.isFalse(r.get("active"))) }                                                             | 'n.active = 0'
        'empty in'               | { q, r -> q.where(r.get("name").in([])) }                                                                    | '1 = 0'
        'not empty in'           | { q, r -> q.where(cb.not(r.get("name").in([]))) }                                                            | 'NOT (1 = 0)'
        'between'                | { q, r -> q.where(cb.between(r.get("age"), 1, 9)) }                                                          | '(n.age BETWEEN ? AND ?)'
        'not between'            | { q, r -> q.where(cb.not(cb.between(r.get("age"), 1, 9))) }                                                  | 'NOT ((n.age BETWEEN ? AND ?))'
        'diff'                   | { q, r -> q.where(cb.greaterThan(cb.diff(r.get("age"), 1), 3)) }                                             | '(n.age - ?) > ?'
        'notLike'                | { q, r -> q.where(cb.notLike(r.get("name"), "a%")) }                                                         | 'NOT (n.name LIKE ?)'
        'like escape'            | { q, r -> q.where(cb.like(r.get("name"), "a!%%", '!' as char)) }                                             | "n.name LIKE ? ESCAPE ?"
        'ilike'                  | { q, r -> q.where(cb.ilike(r.get("name"), "A%")) }                                                           | 'LOWER(n.name) LIKE LOWER(?)'
        'startsWith'             | { q, r -> q.where(cb.startsWithString(r.get("name"), cb.literal("a_"))) }                                     | "n.name LIKE REPLACE(REPLACE(REPLACE(?, '\\', '\\\\'), '%', '\\%'), '_', '\\_') || '%' ESCAPE '\\'"
        'startsWithIgnoreCase'   | { q, r -> q.where(cb.startsWithStringIgnoreCase(r.get("name"), cb.literal("a_"))) }                           | "LOWER(n.name) LIKE LOWER(REPLACE(REPLACE(REPLACE(?, '\\', '\\\\'), '%', '\\%'), '_', '\\_')) || '%' ESCAPE '\\'"
    }

    void "test dates and timestamps are typed literals: #value"() {
        expect:
        OracleSqlFragments.literal(value) == literal

        where:
        value                                                                   | literal
        LocalDate.of(2024, 1, 2)                                                | "DATE '2024-01-02'"
        LocalDateTime.of(2024, 1, 2, 3, 4, 5, 6)                                | "TIMESTAMP '2024-01-02 03:04:05.000000006'"
        OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 0, java.time.ZoneOffset.ofHours(2)) | "TIMESTAMP '2024-01-02 03:04:05.000000000 +02:00'"
        Instant.parse("2024-01-02T03:04:05Z")                                   | "TIMESTAMP '2024-01-02 03:04:05.000000000 +00:00'"
        "it's"                                                                  | "'it''s'"
    }

    void "test orders with a null precedence"() {
        expect:
        select(builder(), { q, r -> q.orderBy(new DefaultOrder(r.get("name"), true, false, jakarta.persistence.criteria.Nulls.LAST), new DefaultOrder(r.get("age"), false, true, jakarta.persistence.criteria.Nulls.FIRST)) })
            .endsWith(' ORDER BY "n__name" ASC NULLS LAST, LOWER("n__age") DESC NULLS FIRST')
    }

    void "test a distinct projection sorts on what it selects"() {
        expect:
        select(builder(), { q, r -> q.select(r.get("name")).distinct(true).orderBy(cb.desc(r.get("name"))) }) == '''SELECT DISTINCT "c0" AS "name" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.name AS "c0")) ORDER BY "c0" DESC'''

        when:
        select(builder(), { q, r -> q.select(r.get("name")).distinct(true).orderBy(cb.desc(r.get("age"))) })

        then:
        def e = thrown(IllegalArgumentException)
        e.message.startsWith("Cannot sort a distinct projection on an expression it does not select")
    }

    void "test a function name is written only when it is an identifier"() {
        expect:
        select(builder(), { q, r -> q.select(cb.function("SYS.DBMS_LOB.GETLENGTH", Integer, r.get("name"))) }).startsWith('SELECT "c0" AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (SYS.DBMS_LOB.GETLENGTH(n.name) AS "c0"')

        when:
        select(builder(), { q, r -> q.select(cb.function("NVL(n.name, 'x') AS \"c0\", LOWER", String, r.get("name"))) })

        then:
        def e = thrown(IllegalArgumentException)
        e.message.startsWith("Function name [NVL(n.name, 'x') AS \"c0\", LOWER] is not a plain identifier")
    }

    void "test a read returns the version of a node"() {
        expect:
        builder().buildFindByIdQuery(registry.getEntity(Note)) == '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Note) WHERE n.code = ? COLUMNS (n.code AS "n__ID_", n.code AS "n__code", 'Note' AS "n__LABEL_", n.version AS "n__version", n.text AS "n__text"))'''
    }

    void "test parameters are bound in the order of their placeholders: #description"() {
        given:
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)

        when:
        def result = ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder())

        then:
        result.query.contains(fragment)
        result.query.count('?') == values.size()
        result.parameterBindings*.value == values
        result.parameterBindings*.name == (0..<values.size()).collect { 'p' + it }

        where:
        description                    | definition                                                                                                                            | fragment                                                      || values
        'selection and where'          | { q, r -> q.select(cb.sum(r.get("age"), 1)).where(cb.equal(r.get("name"), "a")) }                                                     | 'WHERE (n.name = ?) COLUMNS ((n.age + ?) AS "c0")'            || ["a", 1]
        'sort and where'               | { q, r -> q.where(cb.equal(r.get("name"), "a")).orderBy(cb.asc(cb.sum(r.get("age"), 1))) }                                            | 'WHERE (n.name = ?) COLUMNS ('                                || ["a", 1]
        'selection, sort and where'    | { q, r -> q.select(cb.sum(r.get("age"), 1)).where(cb.equal(r.get("name"), "a")).orderBy(cb.asc(cb.prod(r.get("age"), 2))) }           | 'WHERE (n.name = ?) COLUMNS ((n.age + ?) AS "c0", (n.age * ?) AS "c1")' || ["a", 1, 2]
        'selection and subquery'       | { q, r -> q.select(cb.sum(r.get("age"), 1)).where(cb.equal(r.join("movies").get("title"), "a")) }                                     | 'COLUMNS ((n.age + ?) AS "c0", n.id AS "c1")) WHERE "c1" IN (' || [1, "a"]
        'selection of a filtered node' | { q, r -> def m = r.join("movies"); q.multiselect(m.get("title"), cb.sum(r.get("age"), 1)).where(cb.equal(m.get("title"), "a")) }     | 'WHERE (a0.title = ?) COLUMNS ('                              || ["a", 1]
    }

    void "test CAST to #type.simpleName is rejected"() {
        when:
        select(builder(), { q, r -> q.select(r.get("name").cast(type)) })

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "CAST has no Oracle type for " + type.name

        where:
        type << [byte[], String[], Person]
    }

    void "test select #description fails"() {
        when:
        select(builder(), definition)

        then:
        def e = thrown(Exception)
        e.class.simpleName == exception
        e.message == message

        where:
        description | definition | exception | message
        'literal' | { q, r -> q.select(cb.literal(true)).where(cb.equal(r.get("name"), "a")) } | 'IllegalStateException' | '''Parameter expression not supported in selection'''
        'fetch' | { q, r -> r.join("movies", Join.Type.FETCH); q.select(r) } | 'UnsupportedOperationException' | '''Fetching relationships with @Join is not supported for Oracle property graphs: movies'''
        'order by lower relationship' | { q, r -> q.orderBy(cb.asc(cb.lower(r.join("movies").get("title")))) } | 'UnsupportedOperationException' | '''Sorting on a relationship is only supported for Oracle property graphs on a property of the relationship, as GRAPH_TABLE has no OPTIONAL MATCH and would drop the nodes without the relationship: movies.title'''
        'related' | { q, r -> q.where(GraphCriteria.related(r, "movies")) } | 'UnsupportedOperationException' | '''Relationship criteria are not supported for Oracle property graphs: use a finder on the relationship property'''
        'dynamic without attributes' | { q, r -> q.where(cb.isTrue(GraphCriteria.dynamic(r, "active", Boolean))) } | 'IllegalArgumentException' | '''Entity [io.micronaut.data.graph.model.query.builder.entities.Person] has no @DynamicAttributes property to read [active] from'''
        'isNull relationship in or' | { q, r -> q.where(cb.or(cb.equal(r.get("name"), "a"), cb.isNull(r.get("movies")))) } | 'UnsupportedOperationException' | '''Testing that a relationship is absent is only supported for Oracle property graphs on a relationship of the queried node, in a condition every result meets, not inside OR or NOT: movies'''
    }

    void "test dynamic properties read the JSON column"() {
        given:
        def query = cb.createQuery(Pet)
        PersistentEntityRoot root = query.from(Pet)
        query.where(cb.greaterThan(GraphCriteria.dynamic(root, "legs", Integer), 2))

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder()).query.contains(fragment)

        where:
        fragment << ["WHERE (JSON_VALUE(n.attributes, '\$.\"legs\"' RETURNING NUMBER) > ?)"]
    }

    void "test selecting a dynamic property reads the JSON column"() {
        given:
        def query = cb.createQuery(Integer)
        PersistentEntityRoot root = query.from(Pet)
        query.select(GraphCriteria.dynamic(root, "legs", Integer))

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder()).query == expected

        where:
        expected << ['''SELECT "c0" AS "legs" FROM GRAPH_TABLE (g MATCH (n IS Pet) COLUMNS (JSON_VALUE(n.attributes, '$."legs"' RETURNING NUMBER) AS "c0"))''']
    }

    void "test a selected dynamic property named like a column of a graph element has an alias of its own"() {
        given:
        def query = cb.createQuery(Integer)
        PersistentEntityRoot root = query.from(Pet)
        query.select(GraphCriteria.dynamic(root, "storage__gb", Integer))

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder()).query == expected

        where:
        expected << ['''SELECT "c0" AS "storage_gb" FROM GRAPH_TABLE (g MATCH (n IS Pet) COLUMNS (JSON_VALUE(n.attributes, '$."storage__gb"' RETURNING NUMBER) AS "c0"))''']
    }

    void "test dynamic property of type #type.simpleName reads the JSON value as #returning"() {
        given:
        def query = cb.createQuery(Pet)
        PersistentEntityRoot root = query.from(Pet)
        query.where(cb.isNotNull(GraphCriteria.dynamic(root, "value", type)))

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder()).query
            .contains("WHERE (JSON_VALUE(n.attributes, '\$.\"value\"'" + returning + ") IS NOT NULL)")

        where:
        type           | returning
        Integer        | ' RETURNING NUMBER'
        int            | ' RETURNING NUMBER'
        Long           | ' RETURNING NUMBER'
        Double         | ' RETURNING NUMBER'
        BigDecimal     | ' RETURNING NUMBER'
        Boolean        | ' RETURNING BOOLEAN'
        boolean        | ' RETURNING BOOLEAN'
        LocalDate      | ' RETURNING DATE'
        LocalDateTime  | ' RETURNING TIMESTAMP'
        OffsetDateTime | ' RETURNING TIMESTAMP WITH TIME ZONE'
        ZonedDateTime  | ' RETURNING TIMESTAMP WITH TIME ZONE'
        Instant        | ' RETURNING TIMESTAMP WITH TIME ZONE'
        String         | ''
        Object         | ''
    }

    void "test dynamic property names are quoted keys of the JSON path: #name"() {
        given:
        def query = cb.createQuery(Pet)
        PersistentEntityRoot root = query.from(Pet)
        query.where(cb.equal(GraphCriteria.dynamic(root, name, String), "x"))

        expect:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder()).query
            .contains("WHERE (JSON_VALUE(n.attributes, " + path + ") = ?)")

        where:
        name          | path
        'first.name'  | $/'$."first.name"'/$
        'nick name'   | $/'$."nick name"'/$
        "it's"        | $/'$."it''s"'/$
    }

    void "test dynamic property names a JSON path would need to escape are rejected: #name"() {
        given:
        def query = cb.createQuery(Pet)
        PersistentEntityRoot root = query.from(Pet)
        query.where(cb.equal(GraphCriteria.dynamic(root, name, String), "x"))

        when:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder())

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "Schemaless property [" + name + "] cannot be read from an Oracle property graph: its name holds a double quote or a backslash, which a JSON path would need to escape"

        where:
        name << ['say "hi"', 'back\\slash']
    }

    void "test a dynamic property of an entity with two attribute maps is rejected"() {
        given:
        def query = cb.createQuery(Chimera)
        PersistentEntityRoot root = query.from(Chimera)
        query.where(cb.isNotNull(GraphCriteria.dynamic(root, "legs", Integer)))

        when:
        ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, builder())

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'Entity [io.micronaut.data.graph.model.query.builder.entities.Chimera] has more than one @DynamicAttributes property: [attributes] and [extra]'
    }

    void "test path query #description"() {
        given:
        def person = registry.getEntity(Person)
        def movies = person.getPropertyByName("movies")
        def p1 = cb.parameter(Long)
        def p2 = cb.parameter(Long)
        def definitions = [
            rel: new PathQueryDefinition(person, PathQueryDefinition.Kind.RELATIONSHIPS, PathQueryDefinition.Result.ELEMENTS, [movies], Direction.UNDIRECTED, -1, false, p1, p2, null, null, null, false, false),
            relCount: new PathQueryDefinition(person, PathQueryDefinition.Kind.RELATIONSHIPS, PathQueryDefinition.Result.COUNT, [movies], Direction.OUTGOING, -1, false, null, null, null, null, null, false, false),
            relExists: new PathQueryDefinition(person, PathQueryDefinition.Kind.RELATIONSHIPS, PathQueryDefinition.Result.EXISTS, [movies], Direction.INCOMING, -1, false, null, null, null, null, null, false, false),
            relTwo: new PathQueryDefinition(person, PathQueryDefinition.Kind.RELATIONSHIPS, PathQueryDefinition.Result.ELEMENTS, [movies, movies], Direction.OUTGOING, -1, false, null, null, null, null, null, false, false),
            shortest: new PathQueryDefinition(person, PathQueryDefinition.Kind.SHORTEST, PathQueryDefinition.Result.ELEMENTS, [movies], Direction.OUTGOING, 5, false, null, null, null, null, null, false, false),
            anyShortest: new PathQueryDefinition(person, PathQueryDefinition.Kind.SHORTEST, PathQueryDefinition.Result.ELEMENTS, [], Direction.OUTGOING, 5, true, null, null, null, null, null, false, false),
            allShortestCount: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL_SHORTEST, PathQueryDefinition.Result.COUNT, [], Direction.OUTGOING, 5, false, p1, p2, null, null, null, false, false),
            allExists: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL, PathQueryDefinition.Result.EXISTS, [movies], Direction.UNDIRECTED, 3, false, p1, null, null, null, null, false, false),
            noDepth: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL, PathQueryDefinition.Result.COUNT, [movies], Direction.OUTGOING, -1, false, null, null, null, null, null, false, false),
            boundDepth: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL, PathQueryDefinition.Result.COUNT, [movies], Direction.OUTGOING, 5, true, null, null, null, null, null, false, false),
            allPaths: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL, PathQueryDefinition.Result.ELEMENTS, [movies], Direction.OUTGOING, 3, false, p1, p2, null, null, null, false, false),
            allPathsTwo: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL, PathQueryDefinition.Result.ELEMENTS, [movies, movies], Direction.UNDIRECTED, 3, false, p1, null, null, null, null, false, false),
            allPathsAnyType: new PathQueryDefinition(person, PathQueryDefinition.Kind.ALL, PathQueryDefinition.Result.ELEMENTS, [], Direction.OUTGOING, 3, false, p1, p2, null, null, null, false, false),
        ]

        expect:
        expected.startsWith('!')
            ? failure(builder(), definitions[description]) == expected.substring(1)
            : builder().buildPathQuery(definitions[description]).query == expected

        where:
        description | expected
        'rel' | '''SELECT * FROM GRAPH_TABLE (g MATCH (s IS Person) -[r IS ACTED_IN]- (t IS Person) WHERE s.id = ? AND t.id = ? COLUMNS (s.id AS "s__ID_", s.id AS "s__id", 'Person' AS "s__LABEL_", s.name AS "s__name", s.age AS "s__age", s.active AS "s__active", s.status AS "s__status", s.tags AS "s__tags", t.id AS "t__ID_", t.id AS "t__id", 'Person' AS "t__LABEL_", t.name AS "t__name", t.age AS "t__age", t.active AS "t__active", t.status AS "t__status", t.tags AS "t__tags", 'ACTED_IN' AS "r__TYPE_", CASE WHEN s IS SOURCE OF r THEN 1 ELSE 0 END AS "r__FORWARD_"))'''
        'relCount' | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (s IS Person) -[r IS ACTED_IN]-> (t IS Person) COLUMNS (s.id AS "c0"))'''
        'relExists' | '''SELECT 1 AS "result" FROM GRAPH_TABLE (g MATCH (s IS Person) <-[r IS ACTED_IN]- (t IS Person) COLUMNS (s.id AS "c0")) FETCH NEXT 1 ROWS ONLY'''
        'relTwo' | '''!IllegalArgumentException: Relationship finders on Oracle property graphs need exactly one relationship type, for example findRelationshipsByFriends'''
        'shortest' | '''!IllegalArgumentException: Shortest paths are not supported by the SQL/PGQ dialect, which has no shortest path search: return every path up to the depth with findAllPaths'''
        'allShortestCount' | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (s IS Person) -[e]->{1,5} (t IS Person) WHERE s.id = ? AND t.id = ? AND s.id <> t.id AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0"))'''
        'allExists' | '''SELECT 1 AS "result" FROM GRAPH_TABLE (g MATCH (s IS Person) -[e IS ACTED_IN]-{1,3} (t IS Person) WHERE s.id = ? AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0")) FETCH NEXT 1 ROWS ONLY'''
        'noDepth' | '''!IllegalArgumentException: Oracle property graph path queries need a maximum depth: annotate the method with @PathLimit(n), or add an int parameter annotated with @PathLimit'''
        'boundDepth' | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (s IS Person) -[e IS ACTED_IN]->{1,$__pathLimit} (t IS Person) WHERE COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) COLUMNS (s.id AS "c0"))'''
        'allPaths' | '''SELECT * FROM GRAPH_TABLE (g MATCH (s IS Person) -[e IS ACTED_IN]->{1,3} (t IS Person) WHERE s.id = ? AND t.id = ? AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) ONE ROW PER STEP (v1, x, v2) COLUMNS (MATCHNUM() AS "p__M_", ELEMENT_NUMBER(x) AS "p__I_", v1.id AS "v1__ID_", v1.id AS "v1__id", 'Person' AS "v1__LABEL_", v1.name AS "v1__name", v1.age AS "v1__age", v1.active AS "v1__active", v1.status AS "v1__status", v1.tags AS "v1__tags", v2.id AS "v2__ID_", v2.id AS "v2__id", 'Person' AS "v2__LABEL_", v2.name AS "v2__name", v2.age AS "v2__age", v2.active AS "v2__active", v2.status AS "v2__status", v2.tags AS "v2__tags", 'ACTED_IN' AS "x__TYPE_")) ORDER BY "p__M_", "p__I_"'''
        'allPathsTwo' | '''SELECT * FROM GRAPH_TABLE (g MATCH (s IS Person) -[e IS ACTED_IN]-{1,3} (t IS Person) WHERE s.id = ? AND COUNT(DISTINCT JSON_SERIALIZE(EDGE_ID(e))) = COUNT(JSON_SERIALIZE(EDGE_ID(e))) ONE ROW PER STEP (v1, x, v2) COLUMNS (MATCHNUM() AS "p__M_", ELEMENT_NUMBER(x) AS "p__I_", v1.id AS "v1__ID_", v1.id AS "v1__id", 'Person' AS "v1__LABEL_", v1.name AS "v1__name", v1.age AS "v1__age", v1.active AS "v1__active", v1.status AS "v1__status", v1.tags AS "v1__tags", v2.id AS "v2__ID_", v2.id AS "v2__id", 'Person' AS "v2__LABEL_", v2.name AS "v2__name", v2.age AS "v2__age", v2.active AS "v2__active", v2.status AS "v2__status", v2.tags AS "v2__tags", 'ACTED_IN' AS "x__TYPE_", CASE WHEN v1 IS SOURCE OF x THEN 1 ELSE 0 END AS "x__FORWARD_")) ORDER BY "p__M_", "p__I_"'''
        'allPathsAnyType' | '''!IllegalArgumentException: Paths over any relationship type are not supported by the SQL/PGQ dialect, which cannot read the label of an edge: name the relationships of the path'''
    }

    void "test entity queries"() {
        given:
        def person = registry.getEntity(Person)
        def b = builder()

        expect:
        b.buildFindByIdQuery(person) == findById
        b.buildFindAllQuery(person) == findAll
        b.buildCountAllQuery(person) == countAll

        where:
        findById | findAll | countAll
        '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) WHERE n.id = ? COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))''' | '''SELECT * FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "n__ID_", n.id AS "n__id", 'Person' AS "n__LABEL_", n.name AS "n__name", n.age AS "n__age", n.active AS "n__active", n.status AS "n__status", n.tags AS "n__tags"))''' | '''SELECT COUNT(*) AS "result" FROM GRAPH_TABLE (g MATCH (n IS Person) COLUMNS (n.id AS "c0"))'''
    }

    private static String failure(OracleGraphQueryBuilder b, PathQueryDefinition definition) {
        try {
            b.buildPathQuery(definition)
            return "no exception"
        } catch (Exception e) {
            return e.class.simpleName + ": " + e.message
        }
    }

    private static OracleGraphQueryBuilder builder() {
        def metadata = new MutableAnnotationMetadata()
        metadata.addAnnotation(PropertyGraph.name, [value: "g"])
        return new OracleGraphQueryBuilder(metadata)
    }

    private String select(OracleGraphQueryBuilder b, Closure<?> definition) {
        def query = cb.createQuery(Person)
        PersistentEntityRoot root = query.from(Person)
        definition.call(query, root)
        return ((PersistentEntityCriteriaQueryBuilder) query).build(AnnotationMetadata.EMPTY_METADATA, b).query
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
