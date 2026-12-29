package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity(value = "TBL_TEACHER", alias = "t")
case class Teacher(@Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0, name: String)
