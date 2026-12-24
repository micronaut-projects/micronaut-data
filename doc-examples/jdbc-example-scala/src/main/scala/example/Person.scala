package example

import io.micronaut.data.annotation.MappedProperty
import jakarta.persistence.{Entity, GeneratedValue, Id}

@Entity
case class Person(
  @Id @GeneratedValue id: Long = 0,
  name: String,
  age: Int,
  @MappedProperty(value = "long_name_column_legacy_system", alias = "long_name") longName: String
)
