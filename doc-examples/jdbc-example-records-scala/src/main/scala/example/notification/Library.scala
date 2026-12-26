package example.notification

import io.micronaut.data.annotation.{GeneratedValue, Id, Index, MappedEntity, Srid}
import io.micronaut.data.model.geo.Point

@MappedEntity
case class Library(
  name: String,
  email: String,
  capacity: Int,
  @Srid(4326) @Index(columns = Array("location")) location: Point,
  @Id @GeneratedValue id: Long = 0
)
