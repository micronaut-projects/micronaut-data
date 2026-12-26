package example

// tag::movie[]
import io.micronaut.data.annotation.{Id, MappedProperty}
import io.micronaut.data.graph.annotation.{Direction, Node, Relationship}

import java.util

@Node // <1>
class Movie(
  @Id val title: String, // <2>
  @MappedProperty("tagline") val description: String, // <3>
  val released: Int
):

  @Relationship(`type` = "ACTED_IN", direction = Direction.INCOMING) // <4>
  var roles: util.List[Role] = util.ArrayList()

  @Relationship(`type` = "DIRECTED", direction = Direction.INCOMING)
  var directors: util.List[Person] = util.ArrayList()
// end::movie[]
