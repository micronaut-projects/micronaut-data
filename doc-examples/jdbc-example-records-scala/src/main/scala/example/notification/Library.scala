package example.notification

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity
case class Library(
  name: String,
  email: String,
  capacity: Int,
  @Id @GeneratedValue id: Long = 0
)
