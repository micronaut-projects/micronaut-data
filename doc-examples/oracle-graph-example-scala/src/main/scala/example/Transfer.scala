package example

import io.micronaut.data.graph.annotation.{RelationshipId, RelationshipProperties, TargetNode}

import java.math.BigDecimal

// tag::transfer[]
@RelationshipProperties
case class Transfer(
  @RelationshipId id: java.lang.Long,
  amount: BigDecimal,
  @TargetNode to: Account
)
// end::transfer[]
