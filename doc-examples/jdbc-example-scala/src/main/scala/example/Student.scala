package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity(value = "TBL_STUDENT", alias = "s")
case class Student(@Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0, name: String)
