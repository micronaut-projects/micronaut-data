package example

import io.micronaut.data.annotation.Id
import io.micronaut.data.graph.annotation.Node

// tag::person[]
@Node // <1>
case class Person(@Id name: String, born: Int) // <2>
// end::person[]
