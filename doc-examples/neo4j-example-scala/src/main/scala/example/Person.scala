package example

// tag::person[]
import io.micronaut.data.annotation.{AutoPopulated, Id, Relation}
import io.micronaut.data.graph.annotation.{Labels, Node, Relationship}

import java.util
import java.util.UUID

@Node
class Person(val name: String, val born: Int):

  @Id
  @AutoPopulated // <1>
  var id: UUID = null

  @Relationship("FOLLOWS") // <2>
  var follows: util.List[Person] = util.ArrayList()
// end::person[]

  // tag::labels[]
  @Labels // <1>
  var labels: util.Set[String] = util.LinkedHashSet()
  // end::labels[]

  // tag::cascade[]
  @Relationship(value = "KNOWS", cascade = Array(Relation.Cascade.NONE)) // <1>
  var knows: util.List[Person] = util.ArrayList()
  // end::cascade[]
