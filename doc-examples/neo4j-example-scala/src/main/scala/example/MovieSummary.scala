package example

import io.micronaut.serde.annotation.Serdeable

// tag::dto[]
@Serdeable
case class MovieSummary(title: String, released: Int)
// end::dto[]
