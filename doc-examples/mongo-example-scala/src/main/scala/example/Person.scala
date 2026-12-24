package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import org.bson.types.ObjectId

import java.util

@MappedEntity
case class Person(
  name: String,
  age: Int,
  interests: util.List[String] = null,
  @Id @GeneratedValue id: ObjectId = null
)
