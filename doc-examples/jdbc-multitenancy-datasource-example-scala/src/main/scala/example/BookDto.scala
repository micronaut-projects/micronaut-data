package example

import io.micronaut.serde.annotation.Serdeable

@Serdeable
case class BookDto(id: String, title: String, pages: Int)

object BookDto:

  def of(book: Book): BookDto = BookDto(book.id.toString, book.title, book.pages)
