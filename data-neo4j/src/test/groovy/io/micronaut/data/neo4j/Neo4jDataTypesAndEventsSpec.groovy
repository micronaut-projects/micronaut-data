package io.micronaut.data.neo4j

import io.micronaut.data.neo4j.features.AuditedLifecycleNode
import io.micronaut.data.neo4j.features.AuditedLifecycleNodeRepository
import io.micronaut.data.neo4j.features.RichTypeRecord
import io.micronaut.data.neo4j.features.RichTypeRecordRepository
import io.micronaut.data.neo4j.operations.Neo4jRepositoryOperations
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import jakarta.inject.Inject
import spock.lang.Specification

import java.math.BigDecimal
import java.sql.Time
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.Period
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

@MicronautTest(transactional = false)
class Neo4jDataTypesAndEventsSpec extends Specification implements TestPropertyProvider {

    @Inject
    RichTypeRecordRepository richTypeRecordRepository

    @Inject
    AuditedLifecycleNodeRepository auditedLifecycleNodeRepository

    @Inject
    Neo4jRepositoryOperations operations

    @Override
    Map<String, String> getProperties() {
        return ['neo4j.uri': EmbeddedNeo4j.boltUri()]
    }

    void setup() {
        operations.executeQuery("MATCH (n) DETACH DELETE n", [:])
        AuditedLifecycleNode.EVENTS.clear()
    }

    void "temporal, numeric, binary, enum and nullified properties round-trip accurately"() {
        given:
        def instant = Instant.parse("2026-06-15T12:34:56.789Z")
        def localDate = LocalDate.of(2026, 6, 15)
        def localDateTime = LocalDateTime.of(2026, 6, 15, 12, 34, 56, 123000000)
        def zonedDateTime = ZonedDateTime.of(2026, 6, 15, 14, 30, 0, 0, ZoneId.of("Europe/London"))
        def offsetDateTime = OffsetDateTime.of(2026, 6, 15, 9, 15, 30, 0, ZoneOffset.ofHours(2))
        def duration = Duration.ofHours(3).plusMinutes(15).plusSeconds(42)
        def period = Period.of(1, 2, 3)
        def decimal = new BigDecimal("12345.6789")
        def uuid = UUID.randomUUID()
        def bytes = "neo4j-binary".bytes
        def sqlTime = Time.valueOf("11:22:33")
        def entity = new RichTypeRecord(
            "rec-1",
            instant,
            localDate,
            localDateTime,
            zonedDateTime,
            offsetDateTime,
            duration,
            period,
            decimal,
            uuid,
            bytes,
            sqlTime,
            RichTypeRecord.Status.ACTIVE,
            "initial note"
        )

        when:
        richTypeRecordRepository.save(entity)
        def loaded = richTypeRecordRepository.findById("rec-1").get()

        then:
        loaded.instantVal() == instant
        loaded.localDateVal() == localDate
        loaded.localDateTimeVal() == localDateTime
        loaded.zonedDateTimeVal() == zonedDateTime
        loaded.offsetDateTimeVal() == offsetDateTime
        loaded.durationVal() == duration
        loaded.periodVal() == period
        loaded.decimalVal() == decimal
        loaded.uuidVal() == uuid
        loaded.bytesVal() == bytes
        loaded.sqlTimeVal() == sqlTime
        loaded.statusVal() == RichTypeRecord.Status.ACTIVE
        loaded.nullableNote() == "initial note"

        when: "zero and single-unit Period edge cases are saved and previously set fields are cleared to null"
        def updatedInput = new RichTypeRecord(
            "rec-1",
            instant,
            null,
            null,
            null,
            null,
            Duration.ZERO,
            Period.ZERO,
            null,
            uuid,
            null,
            null,
            RichTypeRecord.Status.ARCHIVED,
            null
        )
        richTypeRecordRepository.update(updatedInput)
        def reloaded = richTypeRecordRepository.findById("rec-1").get()

        then:
        reloaded.localDateVal() == null
        reloaded.localDateTimeVal() == null
        reloaded.zonedDateTimeVal() == null
        reloaded.offsetDateTimeVal() == null
        reloaded.durationVal() == Duration.ZERO
        reloaded.periodVal() == Period.ZERO
        reloaded.decimalVal() == null
        reloaded.bytesVal() == null
        reloaded.sqlTimeVal() == null
        reloaded.statusVal() == RichTypeRecord.Status.ARCHIVED
        reloaded.nullableNote() == null

        when: "Period.ofYears(1) round-trips without losing non-day units"
        def yearPeriod = new RichTypeRecord(
            "rec-year",
            null, null, null, null, null, null,
            Period.ofYears(1),
            null, null, null, null, null, null
        )
        richTypeRecordRepository.save(yearPeriod)

        then:
        richTypeRecordRepository.findById("rec-year").get().periodVal() == Period.ofYears(1)
    }

    void "lifecycle callbacks and auditing timestamps fire in order across persist, load, update and remove"() {
        given:
        def node = new AuditedLifecycleNode("audit-1", "v1")

        when:
        def saved = auditedLifecycleNodeRepository.save(node)

        then:
        saved.createdAt != null
        saved.updatedAt != null
        AuditedLifecycleNode.EVENTS == ["prePersist:audit-1", "postPersist:audit-1"]

        when:
        AuditedLifecycleNode.EVENTS.clear()
        def loaded = auditedLifecycleNodeRepository.findById("audit-1").get()

        then:
        loaded.createdAt == saved.createdAt
        AuditedLifecycleNode.EVENTS == ["postLoad:audit-1"]

        when:
        AuditedLifecycleNode.EVENTS.clear()
        def originalCreatedAt = loaded.createdAt
        loaded.label = "v2"
        def updated = auditedLifecycleNodeRepository.update(loaded)

        then:
        updated.createdAt == originalCreatedAt
        updated.updatedAt != null
        !updated.updatedAt.isBefore(originalCreatedAt)
        AuditedLifecycleNode.EVENTS == ["preUpdate:audit-1", "postUpdate:audit-1"]

        when:
        AuditedLifecycleNode.EVENTS.clear()
        auditedLifecycleNodeRepository.delete(updated)

        then:
        !auditedLifecycleNodeRepository.existsById("audit-1")
        AuditedLifecycleNode.EVENTS == ["preRemove:audit-1", "postRemove:audit-1"]
    }
}
