package example

import io.micronaut.data.annotation.Relation
import io.micronaut.serde.annotation.Serdeable

import java.util

@Serdeable
case class Child(
  firstName: String,
  gender: String,
  grade: Int,
  @Relation(Relation.Kind.ONE_TO_MANY)
  pets: util.List[Pet] = util.List.of()
)
