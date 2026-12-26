package example

import io.micronaut.data.annotation.{Id, JsonSubView, JsonView}

// tag::class-example[]
@JsonSubView(entity = classOf[StudentClass], operations = Array(JsonView.Operation.UPDATE, JsonView.Operation.INSERT))
case class StudentScheduleSubView(@Id id: Long)
// end::class-example[]
