package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, Version}
import org.bson.types.ObjectId

// tag::student[]
@MappedEntity
case class Student(
  @Id @GeneratedValue id: ObjectId = null,
  @Version version: java.lang.Long = null,
// end::student[]
  name: String
)
