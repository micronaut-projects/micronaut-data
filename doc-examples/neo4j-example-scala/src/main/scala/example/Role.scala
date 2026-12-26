package example

// tag::role[]
import io.micronaut.data.graph.annotation.{RelationshipId, RelationshipProperties, TargetNode}

import java.util

@RelationshipProperties // <1>
class Role(
  val roles: util.List[String], // <3>
  @TargetNode val person: Person // <4>
):

  @RelationshipId // <2>
  var id: java.lang.Long = null
// end::role[]
