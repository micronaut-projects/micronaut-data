package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class BookDTO(title: String, pages: Int)
