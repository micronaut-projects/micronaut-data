package example

import io.micronaut.data.annotation.{Duplicated, Id, MappedEntity}

// tag::duplicated[]
@Duplicated(tablespace = "PLANS_TSP")
@MappedEntity
case class Plan(@Id code: String, name: String)
// end::duplicated[]
