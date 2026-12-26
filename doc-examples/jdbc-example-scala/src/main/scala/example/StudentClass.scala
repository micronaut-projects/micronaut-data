package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity(value = "TBL_STUDENT_CLASSES", alias = "sc")
case class StudentClass(@Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0, studentId: Long)
