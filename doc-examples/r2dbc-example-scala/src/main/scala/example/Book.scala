package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Relation}
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@MappedEntity
case class Book(
  @Id @GeneratedValue id: Long = 0,
  title: String,
  pages: Int,
  @Relation(Relation.Kind.MANY_TO_ONE) author: Author
)
