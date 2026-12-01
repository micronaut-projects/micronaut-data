package io.micronaut.data.graph.runtime.age

import io.micronaut.data.graph.runtime.GraphValueEncoders
import io.micronaut.json.JsonMapper
import spock.lang.Specification

import java.time.LocalDate
import java.time.LocalTime

class AgeParametersSpec extends Specification {

    void "write parameters as JSON with Micronaut Serialization"() {
        given:
        def jsonMapper = JsonMapper.createDefault()

        expect:
        AgeParameters.write(jsonMapper, [p0: "it's \"quoted\"", p1: 2L, p2: [1, 2], p3: null, p4: true, p5: [k: 1.5d]]) ==
            '{"p0":"it\'s \\"quoted\\"","p1":2,"p2":[1,2],"p3":null,"p4":true,"p5":{"k":1.5}}'
    }

    void "SQL dates and times are written as ISO-8601 strings"() {
        given:
        def encoders = GraphValueEncoders.defaults()
        AgeParameters.registerEncoders(encoders)

        expect: "a time has no instant, so it is not written as a date"
        encoders.encode(java.sql.Time.valueOf(LocalTime.of(13, 45, 30))) == "13:45:30"
        encoders.encode(java.sql.Date.valueOf(LocalDate.of(2026, 12, 1))) == "2026-12-01"
        encoders.encode(new Date(0)) == "1970-01-01T00:00Z"
    }
}
