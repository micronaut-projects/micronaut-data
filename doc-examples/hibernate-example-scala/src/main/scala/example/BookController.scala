package example

import io.micronaut.data.model.{Page, Pageable}
import io.micronaut.http.annotation.{Controller, Get, Post}
import jakarta.validation.Valid

@Controller("/books")
class BookController(bookRepository: BookRepository):

  @Get("/{title}")
  def findByTitleLike(title: String, pageable: Pageable): Page[Book] =
    bookRepository.findByTitleLike(title, pageable)

  @Post("/")
  def save(@Valid book: Book): Book = bookRepository.save(book)
