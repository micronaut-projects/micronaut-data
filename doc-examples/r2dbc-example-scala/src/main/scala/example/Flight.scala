package example

import io.micronaut.data.annotation.{Id, MappedEntity}

// tag::upsert-entity[]
@MappedEntity
case class Flight(@Id number: String, origin: String, destination: String)
// end::upsert-entity[]
