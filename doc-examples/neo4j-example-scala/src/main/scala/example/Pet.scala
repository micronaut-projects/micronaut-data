package example

import io.micronaut.data.graph.annotation.DynamicRelationships
// tag::pet[]
import io.micronaut.data.annotation.Id
import io.micronaut.data.graph.annotation.{DynamicAttributes, Node}
import io.micronaut.data.graph.model.DynamicAttributeHolder

import java.util

@Node
class Pet(@Id val name: String) extends DynamicAttributeHolder: // <1>

  @DynamicAttributes // <2>
  var attributes: util.Map[String, Object] = util.HashMap()

  override def dynamicAttributes(): util.Map[String, Object] = attributes // <3>
// end::pet[]

  // tag::relationships[]
  @DynamicRelationships // <1>
  var related: util.Map[String, util.List[Object]] = util.HashMap()
  // end::relationships[]
