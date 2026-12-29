package example

import io.micronaut.data.annotation.Id
import io.micronaut.data.graph.annotation.{Node, Relationship}

import java.util

// tag::account[]
@Node(value = "accounts", labels = Array("Account")) // <1>
case class Account(
  @Id id: Long, // <2>
  name: String,
  @Relationship("TRANSFERS") transfers: util.List[Transfer] // <3>
)
// end::account[]
