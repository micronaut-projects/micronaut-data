package example

import io.micronaut.data.annotation.{Id, MappedEntity}
import io.micronaut.serde.annotation.Serdeable

// tag::book[]
@Serdeable
@MappedEntity(value = "book", schema = "public")
case class Book(@Id id: Long, title: String)
// end::book[]
