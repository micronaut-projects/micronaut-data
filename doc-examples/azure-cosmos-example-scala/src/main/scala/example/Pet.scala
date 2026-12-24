package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class Pet(givenName: String, `type`: PetType)
