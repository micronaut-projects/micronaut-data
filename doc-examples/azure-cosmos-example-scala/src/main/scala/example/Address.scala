package example

import io.micronaut.data.annotation.Embeddable
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@Embeddable
case class Address(state: String, county: String, city: String)
