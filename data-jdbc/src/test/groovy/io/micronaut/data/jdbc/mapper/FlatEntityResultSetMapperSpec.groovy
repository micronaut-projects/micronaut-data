/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.jdbc.mapper

import io.micronaut.context.ApplicationContext
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.exceptions.NonUniqueResultException
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.runtime.convert.DataConversionService
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper
import io.micronaut.data.tck.entities.Address
import io.micronaut.data.tck.entities.BasicTypes
import io.micronaut.data.tck.entities.Book
import io.micronaut.data.tck.entities.EntityWithIdClass
import io.micronaut.data.tck.entities.Person
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class FlatEntityResultSetMapperSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run()

    @Shared
    DataConversionService conversionService = context.getBean(DataConversionService)

    @Shared
    @AutoCleanup
    Connection connection = DriverManager.getConnection("jdbc:h2:mem:flatmapper;DB_CLOSE_DELAY=-1")

    void "the annotation processor marks the flat entities and the plan follows the marker"() {
        expect:
        FlatEntityMappingPlan.isFlat(entity(FlatTypes))
        FlatEntityMappingPlan.isFlat(entity(FlatRecord))
        FlatEntityMappingPlan.isFlat(entity(Person))
        // Types the getters do not return (char, URL, URI, CharSequence) are converted, as the general mapper does
        FlatEntityMappingPlan.isFlat(entity(BasicTypes))
        // An association
        !FlatEntityMappingPlan.isFlat(entity(Book))
        // A composite identity
        !FlatEntityMappingPlan.isFlat(entity(EntityWithIdClass))
        // A record whose creator leaves the identity to be set, which no record lets a mapper do
        !FlatEntityMappingPlan.isFlat(entity(FlatCreated))

        and: "an entity with a generated mapper is supported whether or not it is flat, and its plan holds the mapper"
        FlatEntityMappingPlan.supports(entity(Book))
        FlatEntityMappingPlan.of(entity(Book)).generatedMapper != null
        FlatEntityMappingPlan.of(entity(FlatRecord)).generatedMapper != null
        FlatEntityMappingPlan.of(entity(FlatRecord), false).generatedMapper == null
        // An enum stored by ordinal has no generated mapper
        FlatEntityMappingPlan.of(entity(FlatTypes)).generatedMapper == null
        !FlatEntityMappingPlan.supports(entity(EntityWithIdClass))

        when: "an entity with associations has no plan without its generated mapper"
        FlatEntityMappingPlan.of(entity(Book), false)

        then:
        thrown(IllegalArgumentException)
    }

    void "the plan resolves the column of every property"() {
        when:
        def plan = FlatEntityMappingPlan.of(entity(FlatTypes), false)

        then:
        plan.columnNames.toList().containsAll(["id", "version", "primitive_integer", "wrapper_long", "renamed_column", "uuid"])
        plan.columnNames.length == 32
    }

    void "maps the same entity as the general mapper"() {
        given:
        def entity = entity(FlatTypes)
        def plan = FlatEntityMappingPlan.of(entity, false)
        createTable("flat_types", plan.columnNames.collect { "$it ${columnType(it)}" })
        execute("INSERT INTO flat_types (id, version, primitive_integer, primitive_long, primitive_boolean, primitive_short, primitive_double, primitive_float, primitive_byte, string, wrapper_integer, wrapper_long, wrapper_boolean, wrapper_short, wrapper_double, wrapper_float, wrapper_byte, big_decimal, big_integer, byte_array, date, local_date_time, zoned_date_time, offset_date_time, local_date, local_time, instant, uuid, renamed_column, suit, suit_ordinal, with_default) VALUES " +
            "(1, 3, 11, 12, TRUE, 13, 1.5, 2.5, 14, 'one', 21, 22, FALSE, 23, 3.5, 4.5, 24, 123.45, 678, X'010203', DATE '2024-01-02', TIMESTAMP '2024-02-03 04:05:06', TIMESTAMP '2024-03-04 05:06:07', TIMESTAMP '2024-03-14 05:06:07', DATE '2024-04-05', TIMESTAMP '1970-01-01 06:07:08', TIMESTAMP '2024-05-06 07:08:09', 'c2b9f4a0-3c9e-4c6e-9a7c-6b1f1a2b3c4d', 'aliased', 'HEARTS', 1, 9)")
        execute("INSERT INTO flat_types (id, version, primitive_integer, primitive_long, primitive_boolean, primitive_short, primitive_double, primitive_float, primitive_byte, string, wrapper_integer, wrapper_long, wrapper_boolean, wrapper_short, wrapper_double, wrapper_float, wrapper_byte, big_decimal, big_integer, byte_array, date, local_date_time, zoned_date_time, offset_date_time, local_date, local_time, instant, uuid, renamed_column, suit, suit_ordinal, with_default) VALUES " +
            "(2, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL)")
        // Zero values in nullable columns, which the typed getters cannot tell from NULL without wasNull
        execute("INSERT INTO flat_types (id, version, primitive_integer, primitive_long, primitive_boolean, primitive_short, primitive_double, primitive_float, primitive_byte, string, wrapper_integer, wrapper_long, wrapper_boolean, wrapper_short, wrapper_double, wrapper_float, wrapper_byte, big_decimal, big_integer, byte_array, date, local_date_time, zoned_date_time, offset_date_time, local_date, local_time, instant, uuid, renamed_column, suit, suit_ordinal, with_default) VALUES " +
            "(3, 0, 0, 0, FALSE, 0, 0, 0, 0, '', 0, 0, FALSE, 0, 0, 0, 0, 0, 0, X'', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '', 'spades', 0, 0)")

        when:
        List<FlatTypes> flat = mapFlat(plan, "SELECT * FROM flat_types ORDER BY id")
        List<FlatTypes> general = mapGeneral(entity, "SELECT * FROM flat_types ORDER BY id")

        then:
        flat.size() == 3
        general.size() == 3
        (0..2).every { sameProperties(entity, flat[it], general[it]) }

        and: "the values are what the row holds"
        flat[0].id == 1L
        flat[0].version == 3L
        flat[0].primitiveInteger == 11
        flat[0].primitiveLong == 12L
        flat[0].primitiveBoolean
        flat[0].primitiveShort == 13 as short
        flat[0].primitiveDouble == 1.5d
        flat[0].primitiveFloat == 2.5f
        flat[0].primitiveByte == 14 as byte
        flat[0].string == "one"
        flat[0].wrapperInteger == 21
        flat[0].wrapperLong == 22L
        flat[0].wrapperBoolean == Boolean.FALSE
        flat[0].wrapperShort == 23 as short
        flat[0].wrapperDouble == 3.5d
        flat[0].wrapperFloat == 4.5f
        flat[0].wrapperByte == 24 as byte
        flat[0].bigDecimal == 123.45G
        flat[0].bigInteger == 678G
        flat[0].byteArray == [1, 2, 3] as byte[]
        flat[0].date == java.sql.Date.valueOf("2024-01-02")
        flat[0].localDateTime == LocalDateTime.of(2024, 2, 3, 4, 5, 6)
        flat[0].zonedDateTime == java.sql.Timestamp.valueOf("2024-03-04 05:06:07").toInstant().atZone(ZoneId.systemDefault())
        flat[0].offsetDateTime == java.sql.Timestamp.valueOf("2024-03-14 05:06:07").toInstant().atZone(ZoneId.systemDefault()).toOffsetDateTime()
        flat[0].localDate == LocalDate.of(2024, 4, 5)
        flat[0].localTime == LocalTime.of(6, 7, 8)
        flat[0].instant == java.sql.Timestamp.valueOf("2024-05-06 07:08:09").toInstant()
        flat[0].uuid == UUID.fromString("c2b9f4a0-3c9e-4c6e-9a7c-6b1f1a2b3c4d")
        flat[0].renamed == "aliased"
        flat[0].suit == FlatTypes.Suit.HEARTS
        flat[0].suitOrdinal == FlatTypes.Suit.SPADES
        flat[0].withDefault == 9

        and: "NULL leaves a wrapper null and a primitive at its initial value"
        flat[1].version == null
        flat[1].wrapperInteger == null
        flat[1].wrapperLong == null
        flat[1].wrapperBoolean == null
        flat[1].wrapperShort == null
        flat[1].wrapperDouble == null
        flat[1].wrapperFloat == null
        flat[1].wrapperByte == null
        flat[1].bigDecimal == null
        flat[1].byteArray == null
        flat[1].localDateTime == null
        flat[1].uuid == null
        flat[1].string == null
        flat[1].suit == null
        flat[1].suitOrdinal == null
        flat[1].primitiveInteger == 0
        flat[1].primitiveLong == 0L
        flat[1].primitiveDouble == 0d
        flat[1].withDefault == 7
        !flat[1].primitiveBoolean

        and: "zero is not NULL"
        flat[2].version == 0L
        flat[2].wrapperInteger == 0
        flat[2].wrapperLong == 0L
        flat[2].wrapperBoolean == Boolean.FALSE
        flat[2].wrapperShort == 0 as short
        flat[2].wrapperDouble == 0d
        flat[2].wrapperFloat == 0f
        flat[2].wrapperByte == 0 as byte
        flat[2].bigDecimal == 0G
        flat[2].byteArray == new byte[0]
        flat[2].string == ""

        and: "a name only the conversion service resolves, and ordinal zero, are not NULL"
        flat[2].suit == FlatTypes.Suit.SPADES
        flat[2].suitOrdinal == FlatTypes.Suit.HEARTS
        flat[2].withDefault == 0

        cleanup:
        execute("DROP TABLE flat_types")
    }

    void "instantiates a record through its constructor"() {
        given:
        def entity = entity(FlatRecord)
        def plan = FlatEntityMappingPlan.of(entity, false)
        createTable("flat_record", ["id BIGINT", "name VARCHAR(255)", "quantity INT", "since DATE", "count INT"])
        execute("INSERT INTO flat_record VALUES (1, 'first', 5, DATE '2024-06-07', 3), (2, 'second', NULL, NULL, 0)")

        when:
        List<FlatRecord> flat = mapFlat(plan, "SELECT * FROM flat_record ORDER BY id")
        List<FlatRecord> general = mapGeneral(entity, "SELECT * FROM flat_record ORDER BY id")

        then:
        flat == general
        flat == [new FlatRecord(1L, "first", 5, LocalDate.of(2024, 6, 7), 3), new FlatRecord(2L, "second", null, null, 0)]

        when: "a non-null constructor argument is NULL"
        execute("INSERT INTO flat_record VALUES (3, NULL, NULL, NULL, 1)")
        mapFlat(plan, "SELECT * FROM flat_record WHERE id = 3")

        then:
        def e = thrown(DataAccessException)
        e.message.contains("Null value read for non-null constructor argument [name]")

        when: "a primitive constructor argument is NULL"
        execute("INSERT INTO flat_record VALUES (4, 'fourth', NULL, NULL, NULL)")
        mapFlat(plan, "SELECT * FROM flat_record WHERE id = 4")

        then:
        e = thrown(DataAccessException)
        e.message.contains("Null value read for non-null constructor argument [count]")

        cleanup:
        execute("DROP TABLE flat_record")
    }

    void "an embeddable whose required constructor argument is NULL is null, as the general mapper reads it"() {
        given: "an embedded projection of a row without the value"
        def entity = entity(Address)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("address", ["street VARCHAR(255)", "zip_code VARCHAR(255)"])
        execute("INSERT INTO address VALUES ('Main St.', '1111'), (NULL, NULL)")

        when:
        List<Address> flat = mapFlat(plan, "SELECT * FROM address ORDER BY street NULLS LAST")
        List<Address> general = mapGeneral(entity, "SELECT * FROM address WHERE street IS NOT NULL")

        then: "the row with the value reads as with the general mapper, the row without is null, not an error"
        flat[0].street == general[0].street
        flat[0].zipCode == general[0].zipCode
        flat[1] == null

        when: "the rows are read the way findAll reads them"
        def mapper = flatMapper(plan)
        List<Address> many = withRows("SELECT * FROM address ORDER BY street NULLS LAST") { ResultSet rs ->
            def manyMapper = mapper.readManyMapper()
            while (rs.next()) {
                manyMapper.processRow(rs)
            }
            manyMapper.getResult()
        }

        then: "the row without the value is skipped, as the general mapper skips it"
        many*.street == ["Main St."]

        when: "the row without the value is read the way a stream reads it"
        withRows("SELECT * FROM address WHERE street IS NULL") { ResultSet rs ->
            rs.next()
            flatMapper(plan).map(rs, Address)
        }

        then: "it is an error, as it is for the general mapper, so a stream never carries null"
        def e = thrown(DataAccessException)
        e.message.contains("Missing result data")

        when: "the row without the value is read the way findOne reads it"
        Address one = withRows("SELECT * FROM address WHERE street IS NULL") { ResultSet rs ->
            def oneMapper = flatMapper(plan).readOneMapper()
            rs.next()
            oneMapper.processRow(rs)
            oneMapper.getResult()
        }

        then:
        one == null

        cleanup:
        execute("DROP TABLE address")
    }

    void "a missing column is reported by name"() {
        given:
        def plan = FlatEntityMappingPlan.of(entity(FlatRecord), false)
        createTable("flat_record", ["id BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO flat_record VALUES (1, 'first')")

        when:
        mapFlat(plan, "SELECT * FROM flat_record")

        then:
        def e = thrown(DataAccessException)
        e.message.contains("[quantity]")

        cleanup:
        execute("DROP TABLE flat_record")
    }

    void "a result set that cannot resolve a column's ordinal is read by the general mapper"() {
        given: "a result set whose named getters work but whose findColumn does not"
        def entity = entity(FlatRecord)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("flat_record", ["id BIGINT", "name VARCHAR(255)", "quantity INT", "since DATE", "count INT"])
        execute("INSERT INTO flat_record VALUES (1, 'first', 5, DATE '2024-06-07', 3), (2, 'second', NULL, NULL, 0)")
        def generalMappers = 0
        def mapper = new FlatEntityResultSetMapper<FlatRecord>(plan, conversionService, null, {
            generalMappers++
            generalMapper(entity)
        })

        when:
        List<FlatRecord> each = withRows("SELECT * FROM flat_record ORDER BY id") { ResultSet rs ->
            def unresolvable = withoutFindColumn(rs)
            List<FlatRecord> result = []
            while (unresolvable.next()) {
                result.add(mapper.readEntity(unresolvable))
            }
            result
        }
        List<FlatRecord> many = withRows("SELECT * FROM flat_record ORDER BY id") { ResultSet rs ->
            def unresolvable = withoutFindColumn(rs)
            def manyMapper = mapper.readManyMapper()
            while (unresolvable.next()) {
                manyMapper.processRow(unresolvable)
            }
            manyMapper.getResult()
        }
        FlatRecord one = withRows("SELECT * FROM flat_record WHERE id = 2") { ResultSet rs ->
            def unresolvable = withoutFindColumn(rs)
            def oneMapper = mapper.readOneMapper()
            unresolvable.next()
            oneMapper.processRow(unresolvable)
            oneMapper.getResult()
        }

        then: "the general mapper read the rows through the named getters"
        each == [new FlatRecord(1L, "first", 5, LocalDate.of(2024, 6, 7), 3), new FlatRecord(2L, "second", null, null, 0)]
        many == each
        one == each[1]
        generalMappers == 1

        when: "a result set that resolves its ordinals is read here again"
        List<FlatRecord> resolved = mapAll(mapper, "SELECT * FROM flat_record ORDER BY id")

        then:
        resolved == each
        generalMappers == 1

        cleanup:
        execute("DROP TABLE flat_record")
    }

    void "a UUID the driver returns as text is converted to a UUID before the property's own conversion"() {
        given: "a property of a domain type stored as a UUID, with a converter from UUID registered"
        def entity = entity(FlatTagged)
        def plan = FlatEntityMappingPlan.of(entity)
        conversionService.addConverter(UUID, FlatTag, { UUID value -> new FlatTag(value) } as java.util.function.Function)
        createTable("flat_tagged", ["id BIGINT", "tag UUID"])
        execute("INSERT INTO flat_tagged VALUES (1, 'c2b9f4a0-3c9e-4c6e-9a7c-6b1f1a2b3c4d'), (2, NULL)")
        def expected = new FlatTag(UUID.fromString("c2b9f4a0-3c9e-4c6e-9a7c-6b1f1a2b3c4d"))

        when: "the driver returns the UUID"
        List<FlatTagged> typed = mapFlat(plan, "SELECT * FROM flat_tagged ORDER BY id")
        List<FlatTagged> general = mapGeneral(entity, "SELECT * FROM flat_tagged ORDER BY id")

        then:
        typed*.tag == [expected, null]
        general*.tag == [expected, null]

        when: "the driver cannot return a UUID and falls back to text"
        List<FlatTagged> text = withRows("SELECT * FROM flat_tagged ORDER BY id") { ResultSet rs ->
            def textual = withTextualUuids(rs)
            List<FlatTagged> result = []
            while (textual.next()) {
                result.add(flatMapper(plan).readEntity(textual))
            }
            result
        }

        then: "the text is a UUID first, then the property's type, with the one converter"
        text*.tag == [expected, null]

        cleanup:
        execute("DROP TABLE flat_tagged")
    }

    void "the identity and the version a constructor does not keep are set again, as the general mapper sets them"() {
        given:
        def entity = entity(FlatVersioned)
        // The hand-written plan: the generated mapper of the entity sets the keys the same way, this covers the flat read
        def plan = FlatEntityMappingPlan.of(entity, false)
        createTable("flat_versioned", ["id BIGINT", "version BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO flat_versioned VALUES (7, 3, 'kept')")

        when:
        List<FlatVersioned> flat = mapFlat(plan, "SELECT * FROM flat_versioned")
        List<FlatVersioned> general = mapGeneral(entity, "SELECT * FROM flat_versioned")

        then: "the constructor started at version zero without an identity, the stored values are set through the setters"
        flat[0].id == 7L
        flat[0].version == 3L
        flat[0].name == "kept"
        general[0].id == 7L
        general[0].version == 3L

        cleanup:
        execute("DROP TABLE flat_versioned")
    }

    void "a read-only version the creator does not keep is applied through its wither, as the general mapper applies it"() {
        given:
        def entity = entity(FlatWithered)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("flat_withered", ["id BIGINT", "version BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO flat_withered VALUES (7, 3, 'withered')")

        when:
        List<FlatWithered> flat = mapFlat(plan, "SELECT * FROM flat_withered")
        List<FlatWithered> general = mapGeneral(entity, "SELECT * FROM flat_withered")

        then: "the creator started at version zero, the copy the wither returns holds the stored version"
        flat[0].id == 7L
        flat[0].version == 3L
        flat[0].name == "withered"
        general[0].id == 7L
        general[0].version == 3L

        cleanup:
        execute("DROP TABLE flat_withered")
    }

    void "a read-only identity the constructor normalizes to an equal but distinct value is applied through its wither"() {
        given:
        def entity = entity(FlatUriKeyed)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("flat_uri_keyed", ["id VARCHAR(255)", "name VARCHAR(255)"])
        execute("INSERT INTO flat_uri_keyed VALUES ('http://Example.com/1', 'cased')")

        when:
        List<FlatUriKeyed> flat = mapFlat(plan, "SELECT * FROM flat_uri_keyed")
        List<FlatUriKeyed> general = mapGeneral(entity, "SELECT * FROM flat_uri_keyed")

        then: "the constructor lower-cased the URI, which stays equal to the stored one; the wither restores the stored text"
        flat[0].id.toString() == "http://Example.com/1"
        general[0].id.toString() == "http://Example.com/1"
        flat[0].name == "cased"

        cleanup:
        execute("DROP TABLE flat_uri_keyed")
    }

    void "the identity is applied before the version when only the version is a constructor argument"() {
        given:
        def entity = entity(FlatMixed)
        // The hand-written plan: the generated mapper of the entity sets the keys the same way, this covers the flat read
        def plan = FlatEntityMappingPlan.of(entity, false)
        createTable("flat_mixed", ["id BIGINT", "version BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO flat_mixed VALUES (7, 3, 'mixed')")

        when:
        List<FlatMixed> flat = mapFlat(plan, "SELECT * FROM flat_mixed")
        List<FlatMixed> general = mapGeneral(entity, "SELECT * FROM flat_mixed")

        then: "the identity setter reset the version, the stored version was set after it"
        flat[0].id == 7L
        flat[0].version == 3L
        flat[0].name == "mixed"
        general[0].id == 7L
        general[0].version == 3L

        cleanup:
        execute("DROP TABLE flat_mixed")
    }

    void "the one mapper rejects a second row before the load listener runs"() {
        given:
        def plan = FlatEntityMappingPlan.of(entity(FlatRecord))
        createTable("flat_record", ["id BIGINT", "name VARCHAR(255)", "quantity INT", "since DATE", "count INT"])
        execute("INSERT INTO flat_record VALUES (1, 'first', 5, NULL, 1), (2, 'second', NULL, NULL, 2)")
        def seen = []
        def mapper = new FlatEntityResultSetMapper<FlatRecord>(plan, conversionService, { e, o -> seen.add(o); o }, { throw new IllegalStateException() })

        when: "two rows are pushed, as findOne pushes them when it requires a unique result"
        withRows("SELECT * FROM flat_record ORDER BY id") { ResultSet rs ->
            def oneMapper = mapper.readOneMapper()
            rs.next()
            oneMapper.processRow(rs)
            rs.next()
            oneMapper.processRow(rs)
        }

        then:
        thrown(NonUniqueResultException)
        seen.isEmpty()

        when: "one row is pushed"
        FlatRecord one = withRows("SELECT * FROM flat_record WHERE id = 1") { ResultSet rs ->
            def oneMapper = mapper.readOneMapper()
            rs.next()
            oneMapper.processRow(rs)
            seen.isEmpty() ? oneMapper.getResult() : null
        }

        then: "the listener ran once the result was asked for"
        one.name() == "first"
        seen*.name() == ["first"]

        when: "every row is pushed, as findAll pushes them"
        seen.clear()
        List<FlatRecord> many = withRows("SELECT * FROM flat_record ORDER BY id") { ResultSet rs ->
            def manyMapper = mapper.readManyMapper()
            while (rs.next()) {
                manyMapper.processRow(rs)
                assert seen.isEmpty()
            }
            manyMapper.getResult()
        }

        then:
        many*.name() == ["first", "second"]
        seen*.name() == ["first", "second"]

        cleanup:
        execute("DROP TABLE flat_record")
    }

    void "the load listener sees every entity"() {
        given:
        def plan = FlatEntityMappingPlan.of(entity(FlatRecord), false)
        createTable("flat_record", ["id BIGINT", "name VARCHAR(255)", "quantity INT", "since DATE", "count INT"])
        execute("INSERT INTO flat_record VALUES (1, 'first', 5, NULL, 1), (2, 'second', NULL, NULL, 2)")
        def seen = []
        def mapper = new FlatEntityResultSetMapper<FlatRecord>(plan, conversionService, { e, o -> seen.add(o); new FlatRecord(o.id(), o.name().toUpperCase(), o.quantity(), o.since(), o.count()) }, { throw new IllegalStateException() })

        when:
        def result = mapAll(mapper, "SELECT * FROM flat_record ORDER BY id")

        then:
        seen*.name() == ["first", "second"]
        result*.name() == ["FIRST", "SECOND"]

        cleanup:
        execute("DROP TABLE flat_record")
    }

    void "a local date time inside a daylight saving gap is converted as the general mapper converts it"() {
        given: "a JVM zone with a gap on that date, pinned before the connection opens since H2 fixes its session zone then"
        TimeZone original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
        Connection gapConnection = DriverManager.getConnection("jdbc:h2:mem:flatmapperdst")
        def entity = entity(FlatTypes)
        def plan = FlatEntityMappingPlan.of(entity, false)
        execute(gapConnection, "CREATE TABLE flat_types (${plan.columnNames.collect { "$it ${columnType(it)}" }.join(', ')})")
        execute(gapConnection, "INSERT INTO flat_types (id, string, local_date_time) VALUES (1, 'gap', TIMESTAMP '2026-03-29 02:30:00')")

        when:
        List<FlatTypes> flat = mapFlat(gapConnection, plan, "SELECT * FROM flat_types")
        List<FlatTypes> general = mapGeneral(gapConnection, entity, "SELECT * FROM flat_types")

        then: "the timestamp is shifted out of the gap, which getObject(LocalDateTime.class) would not do"
        flat[0].localDateTime == general[0].localDateTime
        // How far it is shifted depends on the zone H2 fixed JVM-wide when the first connection of this JVM opened
        // (03:30 for a JVM started in a CET zone, 04:30 for one started in UTC), so only the gap time itself is excluded
        flat[0].localDateTime != LocalDateTime.of(2026, 3, 29, 2, 30)

        cleanup:
        gapConnection?.close()
        TimeZone.setDefault(original)
    }

    private <T> List<T> mapFlat(FlatEntityMappingPlan<T> plan, String sql) {
        mapFlat(connection, plan, sql)
    }

    private <T> List<T> mapFlat(Connection connection, FlatEntityMappingPlan<T> plan, String sql) {
        mapAll(connection, flatMapper(plan), sql)
    }

    /**
     * A flat mapper with the general mapper of the plan's entity to fall back to.
     */
    private <T> FlatEntityResultSetMapper<T> flatMapper(FlatEntityMappingPlan<T> plan) {
        new FlatEntityResultSetMapper<T>(plan, conversionService, null, { generalMapper(plan.entity) })
    }

    private <T> SqlResultEntityTypeMapper<ResultSet, T> generalMapper(RuntimePersistentEntity<T> entity) {
        new SqlResultEntityTypeMapper<ResultSet, T>(entity, new ColumnNameResultSetReader(conversionService), Set.of(), null, conversionService)
    }

    private <T> List<T> mapAll(FlatEntityResultSetMapper<T> mapper, String sql) {
        mapAll(connection, mapper, sql)
    }

    private <T> List<T> mapAll(Connection connection, FlatEntityResultSetMapper<T> mapper, String sql) {
        withRows(connection, sql) { ResultSet rs ->
            List<T> result = []
            while (rs.next()) {
                result.add(mapper.readEntity(rs))
            }
            result
        }
    }

    private <T> List<T> mapGeneral(RuntimePersistentEntity<T> entity, String sql) {
        mapGeneral(connection, entity, sql)
    }

    private <T> List<T> mapGeneral(Connection connection, RuntimePersistentEntity<T> entity, String sql) {
        withRows(connection, sql) { ResultSet rs ->
            def mapper = generalMapper(entity)
            List<T> result = []
            while (rs.next()) {
                result.add(mapper.readEntity(rs))
            }
            result
        }
    }

    private <T> T withRows(String sql, Closure<T> reader) {
        withRows(connection, sql, reader)
    }

    private static <T> T withRows(Connection connection, String sql, Closure<T> reader) {
        Statement statement = connection.createStatement()
        ResultSet rs = statement.executeQuery(sql)
        try {
            return reader.call(rs)
        } finally {
            rs.close()
            statement.close()
        }
    }

    /**
     * The result set with a findColumn that fails, as a driver whose named getters still work.
     */
    private static ResultSet withoutFindColumn(ResultSet rs) {
        Proxy.newProxyInstance(ResultSet.classLoader, [ResultSet] as Class[]) { proxy, method, args ->
            if (method.name == "findColumn") {
                throw new SQLException("findColumn is not supported")
            }
            method.invoke(rs, args)
        } as ResultSet
    }

    /**
     * The result set with a getObject(int, Class) that fails and a getObject(int) returning the UUID as text, as a
     * driver that cannot return a UUID.
     */
    private static ResultSet withTextualUuids(ResultSet rs) {
        Proxy.newProxyInstance(ResultSet.classLoader, [ResultSet] as Class[]) { proxy, method, args ->
            if (method.name == "getObject" && args.length == 2 && args[1] == UUID) {
                throw new SQLException("UUID is not supported")
            }
            if (method.name == "getObject" && args.length == 1) {
                return rs.getString(args[0] as int)
            }
            method.invoke(rs, args)
        } as ResultSet
    }

    private static <T> boolean sameProperties(RuntimePersistentEntity<T> entity, T a, T b) {
        for (def property : [entity.identity] + entity.persistentProperties.toList()) {
            def x = property.property.get(a)
            def y = property.property.get(b)
            boolean same = x instanceof byte[] ? Arrays.equals(x as byte[], y as byte[]) : x == y
            if (!same) {
                throw new AssertionError("Property ${property.name} differs: flat=$x general=$y")
            }
        }
        return true
    }

    private static <T> RuntimePersistentEntity<T> entity(Class<T> type) {
        new RuntimePersistentEntity<T>(BeanIntrospection.getIntrospection(type))
    }

    private void createTable(String name, List<String> columns) {
        execute("DROP TABLE IF EXISTS $name")
        execute("CREATE TABLE $name (${columns.join(', ')})")
    }

    private void execute(String sql) {
        execute(connection, sql)
    }

    private static void execute(Connection connection, String sql) {
        Statement statement = connection.createStatement()
        try {
            statement.execute(sql)
        } finally {
            statement.close()
        }
    }

    private static String columnType(String column) {
        switch (column) {
            case "id": case "version": case "primitive_long": case "wrapper_long": return "BIGINT"
            case "primitive_integer": case "wrapper_integer": case "suit_ordinal": case "with_default": return "INT"
            case "primitive_boolean": case "wrapper_boolean": return "BOOLEAN"
            case "primitive_short": case "wrapper_short": return "SMALLINT"
            case "primitive_double": case "wrapper_double": return "DOUBLE PRECISION"
            case "primitive_float": case "wrapper_float": return "REAL"
            case "primitive_byte": case "wrapper_byte": return "TINYINT"
            case "big_decimal": return "DECIMAL(10, 2)"
            case "big_integer": return "DECIMAL(20)"
            case "date": return "DATE"
            case "byte_array": return "BINARY VARYING(100)"
            // A LocalTime column is a TIMESTAMP, which is how the annotation processor types it
            case "local_date_time": case "zoned_date_time": case "offset_date_time": case "instant": case "local_time": return "TIMESTAMP"
            case "local_date": return "DATE"
            case "uuid": return "UUID"
            default: return "VARCHAR(255)"
        }
    }
}
