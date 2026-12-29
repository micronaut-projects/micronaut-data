package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@MappedEntity
case class Author(@GeneratedValue @Id id: Long = 0, name: String)
