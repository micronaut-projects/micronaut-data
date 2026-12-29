package example

import io.micronaut.data.annotation.Id
import io.micronaut.data.graph.annotation.{Direction, Node, Relationship}

import java.util

// tag::movie[]
@Node
case class Movie(
  @Id title: String,
  released: Int,
  @Relationship(`type` = "DIRECTED", direction = Direction.INCOMING) // <1>
  directors: util.List[Person]
)
// end::movie[]
