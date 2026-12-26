package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

// tag::book[]
@MappedEntity
case class Book(
  title: String,
  pages: Int,
  @Id @GeneratedValue id: Long = 0
)
// end::book[]
