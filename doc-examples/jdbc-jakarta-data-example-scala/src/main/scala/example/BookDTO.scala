package example

import io.micronaut.core.annotation.Introspected

@Introspected
case class BookDTO(title: String, pages: Int)
