package example

import io.micronaut.data.annotation.sql.JoinColumn
import io.micronaut.data.annotation.{GeneratedValue, Id, JsonView, Relation}

import java.util

// tag::class-example[]
@JsonView(entity = classOf[Student])
case class StudentView(
  @Id @GeneratedValue(GeneratedValue.Type.IDENTITY) id: Long = 0,
  name: String,
  @JoinColumn(name = "id", referencedColumnName = "student_id")
  @Relation(Relation.Kind.ONE_TO_MANY)
  schedule: util.List[StudentScheduleSubView]
)
// end::class-example[]
