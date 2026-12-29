package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import org.bson.types.ObjectId

// tag::book[]
@MappedEntity
case class Book(
  title: String,
  pages: Int,
  @Id @GeneratedValue id: ObjectId = null
)
// end::book[]
