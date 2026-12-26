package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class BookSummary(title: String, pages: Int)
