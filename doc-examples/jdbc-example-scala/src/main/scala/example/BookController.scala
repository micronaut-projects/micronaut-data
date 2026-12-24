package example

import io.micronaut.data.model.{Page, Pageable}
import io.micronaut.http.annotation.{Controller, Get}

// tag::controller[]
@Controller("/books")
class BookController(bookRepository: PagedBookRepository):

  @Get // <1>
  def list(pageable: Pageable): Page[BookSummary] = // <2>
    bookRepository.list(pageable) // <3>
// end::controller[]
