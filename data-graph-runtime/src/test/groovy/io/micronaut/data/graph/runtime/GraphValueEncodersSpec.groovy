package io.micronaut.data.graph.runtime

import spock.lang.Specification

import java.sql.Time
import java.sql.Timestamp
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Checks the default encoders of values written to graph databases.
 */
class GraphValueEncodersSpec extends Specification {

    void "JDBC temporal values are written as the values they hold"() {
        given:
        def encoders = GraphValueEncoders.defaults()

        expect: 'a time of day has no instant'
        encoders.encode(Time.valueOf(LocalTime.of(10, 15, 30))) == LocalTime.of(10, 15, 30)
        encoders.encode(java.sql.Date.valueOf(LocalDate.of(2026, 12, 1))) == LocalDate.of(2026, 12, 1)
        encoders.encode(Timestamp.from(OffsetDateTime.of(2026, 12, 1, 10, 0, 0, 0, ZoneOffset.UTC).toInstant())) ==
            OffsetDateTime.of(2026, 12, 1, 10, 0, 0, 0, ZoneOffset.UTC)
    }
}
