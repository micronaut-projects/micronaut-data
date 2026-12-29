package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity
case class Person(
  name: String,
  age: Int,
  @Id @GeneratedValue var id: String = null
)
