package example

import io.micronaut.data.annotation.{Embeddable, Id, JsonSubView, MappedProperty}

@Embeddable
// tag::class-example[]
@JsonSubView(entity = classOf[Teacher])
case class TeacherSubView(
  @Id @MappedProperty("id") teachID: Long,
  @MappedProperty("name") teacher: String
)
// end::class-example[]
