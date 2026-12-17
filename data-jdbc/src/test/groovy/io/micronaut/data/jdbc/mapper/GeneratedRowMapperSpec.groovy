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
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.core.convert.ConversionContext
import io.micronaut.core.convert.TypeConverter
import io.micronaut.data.jdbc.mapper.generated.AbstractOwner
import io.micronaut.data.jdbc.mapper.generated.Backed
import io.micronaut.data.jdbc.mapper.generated.Billed
import io.micronaut.data.jdbc.mapper.generated.Charged
import io.micronaut.data.jdbc.mapper.generated.CopyWithered
import io.micronaut.data.jdbc.mapper.generated.Dated
import io.micronaut.data.jdbc.mapper.generated.Country
import io.micronaut.data.jdbc.mapper.generated.FieldAccessed
import io.micronaut.data.jdbc.mapper.generated.Guarded
import io.micronaut.data.jdbc.mapper.generated.HiddenOwner
import io.micronaut.data.jdbc.mapper.generated.Lenient
import io.micronaut.data.jdbc.mapper.generated.Level
import io.micronaut.data.jdbc.mapper.generated.Leveled
import io.micronaut.data.jdbc.mapper.generated.Ranged
import io.micronaut.data.jdbc.mapper.generated.Reordered
import io.micronaut.data.jdbc.mapper.generated.RequiredLabeled
import io.micronaut.data.jdbc.mapper.generated.Rooted
import io.micronaut.data.jdbc.mapper.generated.ThrowingCreator
import io.micronaut.data.jdbc.mapper.generated.ThrowingSetter
import io.micronaut.data.jdbc.mapper.generated.TintedOwner
import io.micronaut.data.jdbc.mapper.generated.Zipped
import io.micronaut.data.jdbc.mapper.generated.TwoKeyed
import io.micronaut.data.jdbc.mapper.generated.TwoKeyedOwner
import io.micronaut.data.jdbc.mapper.generated.hidden.Hidden
import io.micronaut.data.jdbc.mapper.generated.GeneratedTypes
import io.micronaut.data.jdbc.mapper.generated.GeoPoint
import io.micronaut.data.jdbc.mapper.generated.JsonCreatorTag
import io.micronaut.data.jdbc.mapper.generated.Labeled
import io.micronaut.data.jdbc.mapper.generated.Linked
import io.micronaut.data.jdbc.mapper.generated.NoArgCreatorProbe
import io.micronaut.data.jdbc.mapper.generated.Note
import io.micronaut.data.jdbc.mapper.generated.Money
import io.micronaut.data.jdbc.mapper.generated.Place
import io.micronaut.data.jdbc.mapper.generated.Priced
import io.micronaut.data.jdbc.mapper.generated.PrivateEnumHolder
import io.micronaut.data.jdbc.mapper.generated.PrivateEnumListHolder
import io.micronaut.data.jdbc.mapper.generated.PrivateNoArg
import io.micronaut.data.jdbc.mapper.generated.Slotted
import io.micronaut.data.jdbc.mapper.generated.Probe
import io.micronaut.data.jdbc.mapper.generated.Tag
import io.micronaut.data.jdbc.mapper.generated.Tagged
import io.micronaut.data.jdbc.mapper.generated.Unsupported
import io.micronaut.data.jdbc.mapper.generated.Visit
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.runtime.convert.DataConversionService
import io.micronaut.data.runtime.convert.DatabaseConversionContextFactory
import io.micronaut.data.runtime.mapper.sql.SqlJsonColumnReader
import io.micronaut.data.runtime.mapper.sql.SqlResultEntityTypeMapper
import io.micronaut.json.JsonMapper
import io.micronaut.data.tck.entities.Book
import io.micronaut.data.tck.entities.Order
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Statement
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * The row mappers the annotation processor generates: found by entity, reading every supported type, building
 * embedded values and association targets, through setters and constructors, to the values the general mapper reads.
 */
class GeneratedRowMapperSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(
        // A data source, for the conversion context factory the attribute converters are given
        'datasources.default.url': 'jdbc:h2:mem:generatedmapper;DB_CLOSE_DELAY=-1',
        'datasources.default.driverClassName': 'org.h2.Driver',
        'datasources.default.dialect': 'H2',
        'datasources.default.username': 'sa',
        'datasources.default.password': '',
        'datasources.default.schema-generate': 'NONE',
    )

    @Shared
    DataConversionService conversionService = context.getBean(DataConversionService)

    @Shared
    DatabaseConversionContextFactory conversionContextFactory = context.getBean(DatabaseConversionContextFactory)

    @Shared
    RuntimeEntityRegistry entityRegistry = context.getBean(RuntimeEntityRegistry)

    @Shared
    SqlJsonColumnReader<ResultSet> jsonColumnReader = { -> context.getBean(JsonMapper) } as SqlJsonColumnReader<ResultSet>

    @Shared
    @AutoCleanup
    Connection connection = DriverManager.getConnection("jdbc:h2:mem:generatedmapper;DB_CLOSE_DELAY=-1")

    void "a mapper is generated for the entities it can read and registered as a service"() {
        expect:
        GeneratedRowMappers.find(GeneratedTypes).getClass().name == GeneratedTypes.name + '$JdbcRowMapper'
        GeneratedRowMappers.find(GeneratedTypes).entityType() == GeneratedTypes
        GeneratedRowMappers.find(Place) != null
        GeneratedRowMappers.find(Visit) != null
        GeneratedRowMappers.find(Country) != null
        GeneratedRowMappers.find(Book) != null

        and: "not for an entity with an array property, nor for one whose identity has no setter"
        GeneratedRowMappers.find(Unsupported) == null
        GeneratedRowMappers.find(Order) == null

        and: "not for a creator or a setter declaring a checked exception, which map cannot throw"
        GeneratedRowMappers.find(ThrowingSetter) == null
        GeneratedRowMappers.find(ThrowingCreator) == null

        and: "not for an owner whose association target has no constructor the owner's package can call, while the target itself has a mapper"
        GeneratedRowMappers.find(HiddenOwner) == null
        GeneratedRowMappers.find(Hidden) != null

        and: "not for an owner whose association target is abstract or has a composite identity"
        GeneratedRowMappers.find(AbstractOwner) == null
        GeneratedRowMappers.find(TwoKeyedOwner) == null
        GeneratedRowMappers.find(TwoKeyed) == null

        and: "not for an entity whose property type is a private nested enum, which the mapper could not name (the fixture compiling shows no such mapper was written)"
        GeneratedRowMappers.find(PrivateEnumHolder) == null

        and: "nor when the type is hidden in a type argument, or in an embeddable of another package"
        GeneratedRowMappers.find(PrivateEnumListHolder) == null
        GeneratedRowMappers.find(TintedOwner) == null

        and: "not for an entity with a private constructor alone, which the mapper could not call"
        GeneratedRowMappers.find(PrivateNoArg) == null

        and: "not for an entity embedding a generic value, whose persistent entity is bound to the arguments of whichever owner came first"
        GeneratedRowMappers.find(Slotted) == null

        and: "not for an entity whose embedded value refers back to it, which the general mapper wires to the owner being read"
        GeneratedRowMappers.find(Backed) == null

        and: "not for a read-only version applied through a wither with the introspection's own prefix"
        GeneratedRowMappers.find(CopyWithered) == null

        and: "the columns are the ones a query of the entity selects, embedded leaves (unprefixed unless the embedded property names a prefix) and foreign keys included"
        GeneratedRowMappers.find(Place).columnNames().toList() == ["id", "name", "name", "number", "other_name", "other_number", "lat", "lon", "country_id", "owner_id"]
        GeneratedRowMappers.find(Visit).columnNames().toList() == ["id", "name", "count", "since", "lat", "lon", "country_id"]
        GeneratedRowMappers.find(GeneratedTypes).columnNames().toList().containsAll(["id", "version", "primitive_char", "renamed_column", "with_default"])
    }

    void "reads every type to the value the general mapper reads"() {
        given:
        def entity = entity(GeneratedTypes)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_types", plan.columnNames.collect { "$it ${columnType(it)}" })
        def columns = "(id, version, primitive_integer, primitive_long, primitive_boolean, primitive_short, primitive_double, primitive_float, primitive_byte, primitive_char, string, wrapper_integer, wrapper_long, wrapper_boolean, wrapper_short, wrapper_double, wrapper_float, wrapper_byte, wrapper_char, big_decimal, big_integer, byte_array, date, sql_date, timestamp, local_date_time, zoned_date_time, offset_date_time, local_date, local_time, instant, uuid, renamed_column, suit, with_default)"
        execute("INSERT INTO generated_types $columns VALUES " +
            "(1, 3, 11, 12, TRUE, 13, 1.5, 2.5, 14, 'x', 'one', 21, 22, FALSE, 23, 3.5, 4.5, 24, 'y', 123.45, 678, X'010203', DATE '2024-01-02', DATE '2024-01-03', TIMESTAMP '2024-01-04 01:02:03', TIMESTAMP '2024-02-03 04:05:06', TIMESTAMP '2024-03-04 05:06:07', TIMESTAMP '2024-03-14 05:06:07', DATE '2024-04-05', TIMESTAMP '1970-01-01 06:07:08', TIMESTAMP '2024-05-06 07:08:09', 'c2b9f4a0-3c9e-4c6e-9a7c-6b1f1a2b3c4d', 'aliased', 'HEARTS', 9)")
        execute("INSERT INTO generated_types $columns VALUES " +
            "(2, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL)")
        // Zero values in nullable columns, which the typed getters cannot tell from NULL without wasNull
        execute("INSERT INTO generated_types $columns VALUES " +
            "(3, 0, 0, 0, FALSE, 0, 0, 0, 0, '', '', 0, 0, FALSE, 0, 0, 0, 0, '', 0, 0, X'', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '', 'SPADES', 0)")

        expect:
        plan.generatedMapper != null

        when:
        List<GeneratedTypes> generated = mapGenerated(plan, "SELECT * FROM generated_types ORDER BY id")
        List<GeneratedTypes> general = mapGeneral(entity, "SELECT * FROM generated_types ORDER BY id")

        then:
        generated.size() == 3
        (0..2).every { sameProperties(entity, generated[it], general[it]) }

        and: "the values are what the row holds"
        generated[0].id == 1L
        generated[0].version == 3L
        generated[0].primitiveInteger == 11
        generated[0].primitiveLong == 12L
        generated[0].primitiveBoolean
        generated[0].primitiveShort == 13 as short
        generated[0].primitiveDouble == 1.5d
        generated[0].primitiveFloat == 2.5f
        generated[0].primitiveByte == 14 as byte
        generated[0].primitiveChar == 'x' as char
        generated[0].string == "one"
        generated[0].wrapperInteger == 21
        generated[0].wrapperLong == 22L
        generated[0].wrapperBoolean == Boolean.FALSE
        generated[0].wrapperShort == 23 as short
        generated[0].wrapperDouble == 3.5d
        generated[0].wrapperFloat == 4.5f
        generated[0].wrapperByte == 24 as byte
        generated[0].wrapperChar == 'y' as Character
        generated[0].bigDecimal == 123.45G
        generated[0].bigInteger == 678G
        generated[0].byteArray == [1, 2, 3] as byte[]
        generated[0].date == java.sql.Date.valueOf("2024-01-02")
        generated[0].sqlDate == java.sql.Date.valueOf("2024-01-03")
        generated[0].timestamp == java.sql.Timestamp.valueOf("2024-01-04 01:02:03")
        generated[0].localDateTime == LocalDateTime.of(2024, 2, 3, 4, 5, 6)
        generated[0].zonedDateTime == java.sql.Timestamp.valueOf("2024-03-04 05:06:07").toInstant().atZone(ZoneId.systemDefault())
        generated[0].offsetDateTime == java.sql.Timestamp.valueOf("2024-03-14 05:06:07").toInstant().atZone(ZoneId.systemDefault()).toOffsetDateTime()
        generated[0].localDate == LocalDate.of(2024, 4, 5)
        generated[0].localTime == LocalTime.of(6, 7, 8)
        generated[0].instant == java.sql.Timestamp.valueOf("2024-05-06 07:08:09").toInstant()
        generated[0].uuid == UUID.fromString("c2b9f4a0-3c9e-4c6e-9a7c-6b1f1a2b3c4d")
        generated[0].renamed == "aliased"
        generated[0].suit == GeneratedTypes.Suit.HEARTS
        generated[0].withDefault == 9

        and: "NULL leaves a wrapper null and a primitive at its initial value"
        generated[1].version == null
        generated[1].wrapperInteger == null
        generated[1].wrapperLong == null
        generated[1].wrapperBoolean == null
        generated[1].wrapperChar == null
        generated[1].bigDecimal == null
        generated[1].byteArray == null
        generated[1].localDateTime == null
        generated[1].uuid == null
        generated[1].string == null
        generated[1].suit == null
        generated[1].primitiveInteger == 0
        generated[1].primitiveLong == 0L
        generated[1].primitiveDouble == 0d
        generated[1].primitiveChar == 0 as char
        generated[1].withDefault == 7
        !generated[1].primitiveBoolean

        and: "zero is not NULL"
        generated[2].version == 0L
        generated[2].wrapperInteger == 0
        generated[2].wrapperLong == 0L
        generated[2].wrapperBoolean == Boolean.FALSE
        generated[2].wrapperShort == 0 as short
        generated[2].wrapperDouble == 0d
        generated[2].wrapperFloat == 0f
        generated[2].wrapperByte == 0 as byte
        generated[2].wrapperChar == 0 as Character
        generated[2].bigDecimal == 0G
        generated[2].byteArray == new byte[0]
        generated[2].string == ""
        generated[2].suit == GeneratedTypes.Suit.SPADES
        generated[2].withDefault == 0

        when: "an enum name only the conversion service resolves"
        execute("INSERT INTO generated_types (id, suit) VALUES (4, 'spades')")
        List<GeneratedTypes> lower = mapGenerated(plan, "SELECT * FROM generated_types WHERE id = 4")

        then:
        lower[0].suit == GeneratedTypes.Suit.SPADES
        lower[0].suit == mapGeneral(entity, "SELECT * FROM generated_types WHERE id = 4")[0].suit

        when: "a value no converter accepts fails the way the general mapper fails"
        execute("INSERT INTO generated_types (id, suit) VALUES (5, '')")
        mapGenerated(plan, "SELECT * FROM generated_types WHERE id = 5")

        then:
        def e = thrown(DataAccessException)
        e.message.contains("Cannot convert type [class java.lang.String] with value []")

        cleanup:
        execute("DROP TABLE generated_types")
    }

    void "builds embedded values and association targets through setters"() {
        given:
        def entity = entity(Place)
        def plan = FlatEntityMappingPlan.of(entity)
        // The entity's own name and the street's share a column name, as they would in the entity's table: the
        // street's name is read from the second "name" column, which is what the general mapper does as well
        createTable("generated_place", ["id BIGINT", "name VARCHAR(255)", "number INT", "other_name VARCHAR(255)", "other_number INT", "lat DOUBLE", "lon DOUBLE", "country_id BIGINT", "owner_id BIGINT"])
        execute("INSERT INTO generated_place VALUES (1, 'full', 12, 'Side', 3, 1.5, 2.5, 7, 8)")
        execute("INSERT INTO generated_place VALUES (2, 'empty', NULL, NULL, NULL, NULL, NULL, NULL, NULL)")
        execute("INSERT INTO generated_place VALUES (3, 'partial', 4, 'Only name', NULL, NULL, NULL, NULL, NULL)")

        when:
        List<Place> generated = mapGenerated(plan, "SELECT * FROM generated_place ORDER BY id")
        List<Place> general = mapGeneral(entity, "SELECT * FROM generated_place ORDER BY id")

        then: "every value, embedded or associated, is the general mapper's"
        (0..2).every { samePlace(generated[it], general[it]) }

        and:
        generated[0].street.name == "full"
        generated[0].street.number == 12
        generated[0].otherStreet.name == "Side"
        generated[0].otherStreet.number == 3
        generated[0].point == new GeoPoint(1.5d, 2.5d)
        generated[0].country.id() == 7L
        generated[0].owner.id == 8L
        generated[0].owner.string == null

        and: "a required embedded value exists without a column value, a nullable one and an association do not"
        generated[1].street != null
        generated[1].street.name == "empty"
        generated[1].street.number == null
        generated[1].otherStreet == null
        generated[1].point == null
        generated[1].country == null
        generated[1].owner == null

        and: "one column value is enough for a nullable embedded value"
        generated[2].street.number == 4
        generated[2].otherStreet.name == "Only name"
        generated[2].otherStreet.number == null

        cleanup:
        execute("DROP TABLE generated_place")
    }

    void "a nullable embedded value with one primitive argument NULL fails as the general mapper fails"() {
        given:
        def entity = entity(Place)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_place", ["id BIGINT", "name VARCHAR(255)", "number INT", "other_name VARCHAR(255)", "other_number INT", "lat DOUBLE", "lon DOUBLE", "country_id BIGINT", "owner_id BIGINT"])
        execute("INSERT INTO generated_place VALUES (1, 'half', 1, NULL, NULL, NULL, 2.5, NULL, NULL)")

        when:
        mapGeneral(entity, "SELECT * FROM generated_place")

        then: "the introspection rejects the NULL latitude once the longitude is present"
        DataAccessException general = thrown()
        general.message.startsWith("Error instantiating entity [${GeoPoint.name}]: Null argument specified for [lat]")

        when:
        mapGenerated(plan, "SELECT * FROM generated_place")

        then:
        DataAccessException generated = thrown()
        generated.message == general.message

        cleanup:
        execute("DROP TABLE generated_place")
    }

    void "builds a record through its constructor"() {
        given:
        def entity = entity(Visit)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_visit", ["id BIGINT", "name VARCHAR(255)", "count INT", "since DATE", "lat DOUBLE", "lon DOUBLE", "country_id BIGINT"])
        execute("INSERT INTO generated_visit VALUES (1, 'first', 5, DATE '2024-06-07', 1.5, 2.5, 7), (2, 'second', 0, NULL, NULL, NULL, NULL)")

        when:
        List<Visit> generated = mapGenerated(plan, "SELECT * FROM generated_visit ORDER BY id")
        List<Visit> general = mapGeneral(entity, "SELECT * FROM generated_visit ORDER BY id")

        then:
        generated == general
        generated == [new Visit(1L, "first", 5, LocalDate.of(2024, 6, 7), new GeoPoint(1.5d, 2.5d), new Country(7L)), new Visit(2L, "second", 0, null, null, null)]

        when: "a non-null constructor argument is NULL"
        execute("INSERT INTO generated_visit VALUES (3, NULL, 1, NULL, NULL, NULL, NULL)")
        mapGenerated(plan, "SELECT * FROM generated_visit WHERE id = 3")

        then:
        def e = thrown(DataAccessException)
        e.message.contains("Null value read for non-null constructor argument [name]")

        when: "a primitive constructor argument is NULL"
        execute("INSERT INTO generated_visit VALUES (4, 'fourth', NULL, NULL, NULL, NULL, NULL)")
        mapGenerated(plan, "SELECT * FROM generated_visit WHERE id = 4")

        then:
        e = thrown(DataAccessException)
        e.message.contains("Null value read for non-null constructor argument [count]")

        cleanup:
        execute("DROP TABLE generated_visit")
    }

    void "an entity with a static creator is built through it, as the introspection builds it"() {
        given:
        createTable("generated_probe", ["id BIGINT", "name VARCHAR(255)", "active BOOLEAN"])
        execute("INSERT INTO generated_probe VALUES (1, 'probe', FALSE)")
        createTable("generated_tag", ["id BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO generated_tag VALUES (1, 'lower')")
        createTable("generated_json_creator_tag", ["id BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO generated_json_creator_tag VALUES (1, 'lower')")
        createTable("generated_no_arg_creator_probe", ["id BIGINT", "name VARCHAR(255)", "created BOOLEAN"])
        execute("INSERT INTO generated_no_arg_creator_probe VALUES (1, 'probe', FALSE)")

        when:
        List<Probe> probes = mapGenerated(FlatEntityMappingPlan.of(entity(Probe)), "SELECT * FROM generated_probe")
        List<Tag> tags = mapGenerated(FlatEntityMappingPlan.of(entity(Tag)), "SELECT * FROM generated_tag")

        then: "the creator's parameters come from the columns, the rest from the setters"
        probes[0].id == 1L
        probes[0].name == "probe"
        !probes[0].active
        def general = mapGeneral(entity(Probe), "SELECT * FROM generated_probe")
        probes*.id == general*.id && probes*.name == general*.name && probes*.active == general*.active

        and: "the record's creator normalizes the component, which the canonical constructor would not"
        tags == [new Tag(1L, "LOWER")]
        tags == mapGeneral(entity(Tag), "SELECT * FROM generated_tag")

        when: "the creator is one by stereotype only"
        List<JsonCreatorTag> jsonTags = mapGenerated(FlatEntityMappingPlan.of(entity(JsonCreatorTag)), "SELECT * FROM generated_json_creator_tag")

        then:
        jsonTags == [new JsonCreatorTag(1L, "LOWER")]
        jsonTags == mapGeneral(entity(JsonCreatorTag), "SELECT * FROM generated_json_creator_tag")

        when: "a parameterless static creator is the only way to instantiate the entity"
        List<NoArgCreatorProbe> created = mapGenerated(FlatEntityMappingPlan.of(entity(NoArgCreatorProbe)), "SELECT * FROM generated_no_arg_creator_probe")

        then: "it is called, then the setters"
        created[0].id == 1L
        created[0].name == "probe"
        created[0].created
        created[0].created == mapGeneral(entity(NoArgCreatorProbe), "SELECT * FROM generated_no_arg_creator_probe")[0].created

        cleanup:
        execute("DROP TABLE generated_probe")
        execute("DROP TABLE generated_tag")
        execute("DROP TABLE generated_no_arg_creator_probe")
        execute("DROP TABLE generated_json_creator_tag")
    }

    void "a property with an attribute converter is read in its persisted type and converted by the converter"() {
        given: "the entity as the runtime registers it, with its converters resolved"
        RuntimePersistentEntity<Priced> entity = entityRegistry.getEntity(Priced)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_priced", ["id BIGINT", "amount BIGINT", "cents VARCHAR(20)"])
        execute("INSERT INTO generated_priced VALUES (1, 1250, '99'), (2, NULL, NULL)")

        expect:
        plan.generatedMapper != null
        plan.generatedMapper.propertyPaths().toList() == ["id", "amount", "cents"]

        when:
        List<Priced> generated = mapGenerated(plan, "SELECT * FROM generated_priced ORDER BY id")
        List<Priced> general = mapGeneral(entity, "SELECT * FROM generated_priced ORDER BY id")

        then: "the converter is applied to the persisted value, a NULL included, as the general mapper applies it"
        generated*.amount == [new Money(1250L), new Money(0L)]
        generated*.cents == [99L, 0L]
        generated*.amount == general*.amount
        generated*.cents == general*.cents

        cleanup:
        execute("DROP TABLE generated_priced")
    }

    void "an attribute converter receives the value the general mapper reads for the data type, so a query that falls back to it agrees"() {
        given: "a converter persisting BigInteger, which the DECIMAL column is not read as by either mapper"
        RuntimePersistentEntity<Billed> entity = entityRegistry.getEntity(Billed)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_billed", ["id BIGINT", "amount DECIMAL(20)"])
        execute("INSERT INTO generated_billed VALUES (1, 1250)")

        expect:
        plan.generatedMapper != null

        when:
        mapGeneral(entity, "SELECT * FROM generated_billed")

        then: "the general mapper hands the converter the BigDecimal it read for the data type"
        ClassCastException generalFailure = thrown()

        when:
        mapGenerated(plan, "SELECT * FROM generated_billed")

        then: "so does the generated mapper, instead of converting first and disagreeing with a joined query"
        ClassCastException generatedFailure = thrown()
        generatedFailure.message == generalFailure.message

        cleanup:
        execute("DROP TABLE generated_billed")
    }

    void "a nullable embedded value is rejected by its creator parameters' nullability, as the introspection rejects it"() {
        given:
        def entity = entity(Labeled)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_labeled", ["id BIGINT", "text VARCHAR(255)", "size INT"])
        execute("INSERT INTO generated_labeled VALUES (1, NULL, 3)")

        when: "the text parameter accepts null although the property never is"
        List<Labeled> generated = mapGenerated(plan, "SELECT * FROM generated_labeled")
        List<Labeled> general = mapGeneral(entity, "SELECT * FROM generated_labeled")

        then:
        generated[0].label.text == "untitled"
        generated[0].label.size == 3
        general[0].label.text == "untitled"

        when: "the size parameter rejects null although the property may be"
        execute("DELETE FROM generated_labeled")
        execute("INSERT INTO generated_labeled VALUES (2, 'named', NULL)")
        mapGeneral(entity, "SELECT * FROM generated_labeled")

        then:
        DataAccessException generalFailure = thrown()
        generalFailure.message.contains("Null argument specified for [size]")

        when:
        mapGenerated(plan, "SELECT * FROM generated_labeled")

        then:
        DataAccessException generatedFailure = thrown()
        generatedFailure.message == generalFailure.message

        cleanup:
        execute("DROP TABLE generated_labeled")
    }

    void "a root entity is rejected by its creator parameters' nullability after its properties', as the general mapper rejects it"() {
        given: "a nullable property whose constructor parameter is not declared nullable"
        def entity = entity(Rooted)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_rooted", ["id BIGINT", "note VARCHAR(255)"])
        execute("INSERT INTO generated_rooted VALUES (1, NULL)")

        expect:
        plan.generatedMapper != null

        when:
        mapGeneral(entity, "SELECT * FROM generated_rooted")

        then:
        DataAccessException generalFailure = thrown()
        generalFailure.message.contains("Null argument specified for [note]")

        when:
        mapGenerated(plan, "SELECT * FROM generated_rooted")

        then:
        DataAccessException generatedFailure = thrown()
        generatedFailure.message == generalFailure.message

        cleanup:
        execute("DROP TABLE generated_rooted")
    }

    void "an attribute converter receives null for a SQL NULL in a primitive column, as the index reader hands it"() {
        given: "a converter that tells NULL from zero"
        RuntimePersistentEntity<Charged> entity = entityRegistry.getEntity(Charged)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_charged", ["id BIGINT", "amount BIGINT"])
        execute("INSERT INTO generated_charged VALUES (1, 0), (2, NULL)")

        expect:
        plan.generatedMapper != null

        when:
        List<Charged> generated = mapGenerated(plan, "SELECT * FROM generated_charged ORDER BY id")
        List<Charged> general = mapGeneral(entity, "SELECT * FROM generated_charged ORDER BY id")

        then:
        generated*.amount == [new Money(0L), null]
        generated*.amount == general*.amount

        cleanup:
        execute("DROP TABLE generated_charged")
    }

    void "a required embedded value is rejected by its creator parameters' nullability too"() {
        given:
        def entity = entity(RequiredLabeled)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_required_labeled", ["id BIGINT", "text VARCHAR(255)", "size INT"])
        execute("INSERT INTO generated_required_labeled VALUES (1, NULL, 3)")

        when: "a non-nullable property is NULL: the general mapper leaves a required embeddable null before the creator is reached"
        List<RequiredLabeled> generated = mapGenerated(plan, "SELECT * FROM generated_required_labeled")
        List<RequiredLabeled> general = mapGeneral(entity, "SELECT * FROM generated_required_labeled")

        then:
        general[0].label == null
        generated[0].label == null

        when: "the parameter not declared nullable rejects the NULL its nullable property admits"
        execute("DELETE FROM generated_required_labeled")
        execute("INSERT INTO generated_required_labeled VALUES (2, 'named', NULL)")
        mapGeneral(entity, "SELECT * FROM generated_required_labeled")

        then:
        DataAccessException generalFailure = thrown()
        generalFailure.message.contains("Null argument specified for [size]")

        when:
        mapGenerated(plan, "SELECT * FROM generated_required_labeled")

        then:
        DataAccessException generatedFailure = thrown()
        generatedFailure.message == generalFailure.message

        cleanup:
        execute("DROP TABLE generated_required_labeled")
    }

    void "the generated call binds to the selected creator when the column is read in another type"() {
        given: "a creator taking java.util.Date and an overload taking the Timestamp read, which declares a checked exception"
        def entity = entity(Dated)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_dated", ["id BIGINT", "at TIMESTAMP"])
        execute("INSERT INTO generated_dated VALUES (1, '2024-05-06 07:08:09')")

        expect: "the fixture compiling with the generated mapper is the test of the binding"
        plan.generatedMapper != null

        when:
        List<Dated> generated = mapGenerated(plan, "SELECT * FROM generated_dated")
        List<Dated> general = mapGeneral(entity, "SELECT * FROM generated_dated")

        then:
        generated[0].at.time == general[0].at.time

        cleanup:
        execute("DROP TABLE generated_dated")
    }

    void "a read-only version with a custom wither prefix is applied by the flat read through the introspection"() {
        given:
        def entity = entity(CopyWithered)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_copy_withered", ["id BIGINT", "version BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO generated_copy_withered VALUES (1, 9, 'kept')")

        expect:
        plan.generatedMapper == null

        when:
        List<CopyWithered> flat = mapFlat(plan, "SELECT * FROM generated_copy_withered")
        List<CopyWithered> general = mapGeneral(entity, "SELECT * FROM generated_copy_withered")

        then: "the constructor dropped the version; copyVersion restored it in both mappers"
        flat[0].version == 9L
        general[0].version == 9L

        cleanup:
        execute("DROP TABLE generated_copy_withered")
    }

    void "a record is built through its canonical constructor, not an overload naming the same parameters"() {
        given:
        def entity = entity(Reordered)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_reordered", ["id BIGINT", "name VARCHAR(255)"])
        execute("INSERT INTO generated_reordered VALUES (7, 'seven')")

        expect:
        plan.generatedMapper != null

        when:
        List<Reordered> generated = mapGenerated(plan, "SELECT * FROM generated_reordered")
        List<Reordered> general = mapGeneral(entity, "SELECT * FROM generated_reordered")

        then:
        generated[0] == new Reordered(7L, "seven")
        generated[0] == general[0]

        cleanup:
        execute("DROP TABLE generated_reordered")
    }

    void "a constructor-bound association with a NULL foreign key receives the identity-only target the general mapper builds"() {
        given:
        def entity = entity(Linked)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_linked", ["id BIGINT", "target_id BIGINT"])
        execute("INSERT INTO generated_linked VALUES (1, NULL), (2, 5)")

        expect:
        plan.generatedMapper != null

        when:
        List<Linked> generated = mapGenerated(plan, "SELECT * FROM generated_linked ORDER BY id")
        List<Linked> general = mapGeneral(entity, "SELECT * FROM generated_linked ORDER BY id")

        then: "a target with a null identity for the NULL, as the general mapper hands a constructor"
        general[0].target != null
        general[0].target.id == null
        generated[0].target != null
        generated[0].target.id == null
        generated[1].target.id == 5L
        general[1].target.id == 5L

        cleanup:
        execute("DROP TABLE generated_linked")
    }

    void "an embedded value's columns follow the embeddable's own naming strategy"() {
        given: "the owner's strategy would name the column zip_code, the embeddable's names it zipCode"
        def entity = entity(Zipped)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_zipped", ["id BIGINT", "zip_code VARCHAR(20)", "zipCode VARCHAR(20)"])
        execute("INSERT INTO generated_zipped VALUES (1, 'wrong', 'right')")

        expect:
        plan.generatedMapper != null
        plan.generatedMapper.columnNames().toList() == ["id", "zipCode"]

        when:
        List<Zipped> generated = mapGenerated(plan, "SELECT * FROM generated_zipped")
        List<Zipped> general = mapGeneral(entity, "SELECT * FROM generated_zipped")

        then:
        general[0].zip.zipCode == "right"
        generated[0].zip.zipCode == "right"

        cleanup:
        execute("DROP TABLE generated_zipped")
    }

    void "the general mapper wires an embedded back-reference to the owner being read"() {
        given: "the entity as the registry shares it, so the association's target is the owner's own persistent entity"
        RuntimePersistentEntity<Backed> entity = entityRegistry.getEntity(Backed)
        createTable("generated_backed", ["id BIGINT", "label VARCHAR(20)", "owner_id BIGINT"])
        execute("INSERT INTO generated_backed VALUES (1, 'self', 1)")

        when:
        List<Backed> general = mapGeneral(entity, "SELECT * FROM generated_backed")

        then: "which is why no mapper is generated for the entity"
        general[0].backing.owner.is(general[0])
        GeneratedRowMappers.find(Backed) == null

        cleanup:
        execute("DROP TABLE generated_backed")
    }

    void "a JSON column is read through the query's JSON column reader"() {
        given:
        def entity = entity(Tagged)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_tagged", ["id BIGINT", "attributes VARCHAR(1000)", "note VARCHAR(1000)"])
        execute("INSERT INTO generated_tagged VALUES (1, '{\"colour\":\"red\",\"size\":\"L\"}', '{\"title\":\"first\",\"stars\":4}')")
        execute("INSERT INTO generated_tagged VALUES (2, NULL, 'null')")

        expect:
        plan.generatedMapper != null

        when:
        List<Tagged> generated = mapGenerated(plan, "SELECT * FROM generated_tagged ORDER BY id")
        List<Tagged> general = mapGeneral(entity, "SELECT * FROM generated_tagged ORDER BY id")

        then:
        generated[0].attributes == [colour: "red", size: "L"]
        generated[0].note == new Note("first", 4)
        generated[1].attributes == null
        generated[1].note == null
        generated*.attributes == general*.attributes
        generated*.note == general*.note

        cleanup:
        execute("DROP TABLE generated_tagged")
    }

    void "an entity the introspection writes through its fields has no mapper and is read by the flat mapper"() {
        given:
        def entity = entity(FieldAccessed)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_field_accessed", ["id BIGINT", "name VARCHAR(255)", "count INT"])
        execute("INSERT INTO generated_field_accessed VALUES (1, 'fields', 3)")
        execute("INSERT INTO generated_field_accessed VALUES (2, NULL, NULL)")

        expect: "no mapper, rather than one dropping the fields"
        GeneratedRowMappers.find(FieldAccessed) == null
        plan.generatedMapper == null

        when:
        List<FieldAccessed> flat = mapFlat(plan, "SELECT * FROM generated_field_accessed ORDER BY id")
        List<FieldAccessed> general = mapGeneral(entity, "SELECT * FROM generated_field_accessed ORDER BY id")

        then:
        (0..1).every { sameProperties(entity, flat[it], general[it]) }
        flat[0].name == "fields"
        flat[0].count == 3
        flat[1].name == null

        cleanup:
        execute("DROP TABLE generated_field_accessed")
    }

    void "a NULL foreign key leaves the association setter uncalled"() {
        given:
        def entity = entity(Guarded)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_guarded", ["id BIGINT", "country_id BIGINT"])
        execute("INSERT INTO generated_guarded VALUES (1, 7)")
        execute("INSERT INTO generated_guarded VALUES (2, NULL)")

        when:
        List<Guarded> generated = mapGenerated(plan, "SELECT * FROM generated_guarded ORDER BY id")
        List<Guarded> general = mapGeneral(entity, "SELECT * FROM generated_guarded ORDER BY id")

        then: "the setter, which rejects null, was not called for the NULL key, as with the general mapper"
        generated[0].country == new Country(7L)
        generated[1].country == null
        (0..1).every { generated[it].country == general[it].country }

        cleanup:
        execute("DROP TABLE generated_guarded")
    }

    void "a nullable embedded value built through a constructor is null when its arguments are, whatever its setter columns hold"() {
        given:
        def entity = entity(Ranged)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_ranged", ["id BIGINT", "low INT", "high INT"])
        execute("INSERT INTO generated_ranged VALUES (1, 1, 5)")
        execute("INSERT INTO generated_ranged VALUES (2, NULL, 5)")
        execute("INSERT INTO generated_ranged VALUES (3, 2, NULL)")

        when:
        List<Ranged> generated = mapGenerated(plan, "SELECT * FROM generated_ranged ORDER BY id")
        List<Ranged> general = mapGeneral(entity, "SELECT * FROM generated_ranged ORDER BY id")

        then:
        generated[0].range.low == 1
        generated[0].range.high == 5
        generated[1].range == null
        generated[2].range.low == 2
        generated[2].range.high == null

        and: "which is what the general mapper reads"
        (0..2).every { generated[it].range?.low == general[it].range?.low && generated[it].range?.high == general[it].range?.high && (generated[it].range == null) == (general[it].range == null) }

        cleanup:
        execute("DROP TABLE generated_ranged")
    }

    void "a value the conversion service converts is converted with the property's argument, annotations included"() {
        given: "a converter that accepts the stored value in any case only for a property annotated @Lenient"
        conversionService.addConverter(String, Level, { String value, Class<Level> target, ConversionContext ctx ->
            ctx.annotationMetadata.hasAnnotation(Lenient) ? Optional.of(Level.valueOf(value.toUpperCase())) : Optional.empty()
        } as TypeConverter<String, Level>)
        def entity = entity(Leveled)
        def plan = FlatEntityMappingPlan.of(entity)
        createTable("generated_leveled", ["id BIGINT", "level VARCHAR(10)"])
        execute("INSERT INTO generated_leveled VALUES (1, 'high')")

        when:
        List<Leveled> generated = mapGenerated(plan, "SELECT * FROM generated_leveled")
        List<Leveled> general = mapGeneral(entity, "SELECT * FROM generated_leveled")

        then:
        generated[0].level == Level.HIGH
        general[0].level == Level.HIGH

        cleanup:
        execute("DROP TABLE generated_leveled")
    }

    void "the mapper of an entity is found through the entity's class loader"() {
        given: "a class loader defining the entity and its mapper anew, a child of the one that loaded data-jdbc"
        URL[] classes = [Probe.protectionDomain.codeSource.location].toArray(new URL[0])
        URLClassLoader child = new URLClassLoader(classes, Probe.classLoader) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("io.micronaut.data.jdbc.mapper.generated.")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> c = findLoadedClass(name) ?: findClass(name)
                        if (resolve) {
                            resolveClass(c)
                        }
                        return c
                    }
                }
                return super.loadClass(name, resolve)
            }
        }
        Class<?> probe = child.loadClass(Probe.name)

        expect:
        probe != Probe
        GeneratedRowMappers.find(Probe).entityType() == Probe
        GeneratedRowMappers.find(probe) != null
        GeneratedRowMappers.find(probe).entityType() == probe
        GeneratedRowMappers.find(probe).getClass().classLoader == child

        cleanup:
        child.close()
    }

    void "the generated mapper is used directly with resolved ordinals"() {
        given:
        def mapper = GeneratedRowMappers.find(Country)
        createTable("generated_country", ["extra VARCHAR(10)", "id BIGINT"])
        execute("INSERT INTO generated_country VALUES ('x', 42)")
        Statement statement = connection.createStatement()
        ResultSet rs = statement.executeQuery("SELECT * FROM generated_country")

        when:
        rs.next()
        Country country = mapper.map(rs, [2] as int[], FlatEntityMappingPlan.of(entity(Country)).createContext(conversionService, conversionContextFactory, null, null))

        then:
        country.id() == 42L

        cleanup:
        rs.close()
        statement.close()
        execute("DROP TABLE generated_country")
    }

    private static boolean samePlace(Place a, Place b) {
        assert a.id == b.id
        assert a.name == b.name
        assert a.street?.name == b.street?.name
        assert a.street?.number == b.street?.number
        assert (a.street == null) == (b.street == null)
        assert a.otherStreet?.name == b.otherStreet?.name
        assert a.otherStreet?.number == b.otherStreet?.number
        assert (a.otherStreet == null) == (b.otherStreet == null)
        assert a.point == b.point
        assert a.country == b.country
        assert a.owner?.id == b.owner?.id
        assert (a.owner == null) == (b.owner == null)
        return true
    }

    private <T> List<T> mapGenerated(FlatEntityMappingPlan<T> plan, String sql) {
        assert plan.generatedMapper != null
        return mapFlat(plan, sql)
    }

    private <T> List<T> mapFlat(FlatEntityMappingPlan<T> plan, String sql) {
        Statement statement = connection.createStatement()
        ResultSet rs = statement.executeQuery(sql)
        try {
            def mapper = new FlatEntityResultSetMapper<T>(plan, conversionService, null, { throw new IllegalStateException("No general mapper needed") }, conversionContextFactory, jsonColumnReader, new ColumnNameResultSetReader(conversionService))
            List<T> result = []
            while (rs.next()) {
                result.add(mapper.readEntity(rs))
            }
            return result
        } finally {
            rs.close()
            statement.close()
        }
    }

    private <T> List<T> mapGeneral(RuntimePersistentEntity<T> entity, String sql) {
        Statement statement = connection.createStatement()
        ResultSet rs = statement.executeQuery(sql)
        try {
            def mapper = new SqlResultEntityTypeMapper<ResultSet, T>(entity, new ColumnNameResultSetReader(conversionService), Set.of(), jsonColumnReader, null, conversionService, conversionContextFactory)
            List<T> result = []
            while (rs.next()) {
                result.add(mapper.readEntity(rs))
            }
            return result
        } finally {
            rs.close()
            statement.close()
        }
    }

    private static <T> boolean sameProperties(RuntimePersistentEntity<T> entity, T a, T b) {
        for (def property : [entity.identity] + entity.persistentProperties.toList()) {
            def x = property.property.get(a)
            def y = property.property.get(b)
            boolean same = x instanceof byte[] ? Arrays.equals(x as byte[], y as byte[]) : x == y
            if (!same) {
                throw new AssertionError("Property ${property.name} differs: generated=$x general=$y")
            }
        }
        return true
    }

    private <T> RuntimePersistentEntity<T> entity(Class<T> type) {
        new RuntimePersistentEntity<T>(type)
    }

    private void createTable(String name, List<String> columns) {
        execute("CREATE TABLE $name (${columns.join(', ')})")
    }

    private void execute(String sql) {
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
            case "primitive_integer": case "wrapper_integer": case "with_default": return "INT"
            case "primitive_boolean": case "wrapper_boolean": return "BOOLEAN"
            case "primitive_short": case "wrapper_short": return "SMALLINT"
            case "primitive_byte": case "wrapper_byte": return "TINYINT"
            case "primitive_double": case "wrapper_double": return "DOUBLE"
            case "primitive_float": case "wrapper_float": return "REAL"
            case "primitive_char": case "wrapper_char": return "VARCHAR(1)"
            case "big_decimal": return "DECIMAL(10, 2)"
            case "big_integer": return "DECIMAL(20)"
            case "byte_array": return "VARBINARY(16)"
            case "date": case "sql_date": case "local_date": return "DATE"
            case "timestamp": case "local_date_time": case "zoned_date_time": case "offset_date_time": case "local_time": case "instant": return "TIMESTAMP"
            case "uuid": return "UUID"
            default: return "VARCHAR(255)"
        }
    }
}
