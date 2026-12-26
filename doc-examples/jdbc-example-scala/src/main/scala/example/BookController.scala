package example

import io.micronaut.data.model.{Page, Pageable}
import io.micronaut.http.annotation.{Controller, Get}
import io.micronaut.scheduling.TaskExecutors
import io.micronaut.scheduling.annotation.ExecuteOn

// tag::controller[]
@Controller("/books")
@ExecuteOn(TaskExecutors.BLOCKING)
class BookController(bookRepository: PagedBookRepository):

  @Get // <1>
  def list(pageable: Pageable): Page[BookSummary] = // <2>
    bookRepository.list(pageable) // <3>
// end::controller[]
