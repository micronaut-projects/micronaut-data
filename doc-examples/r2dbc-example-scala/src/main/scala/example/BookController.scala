package example

import io.micronaut.http.HttpResponse
import io.micronaut.http.annotation.{Controller, Delete, Get, Post, Put}
import io.micronaut.transaction.annotation.Transactional
import jakarta.validation.Valid
import reactor.core.publisher.{Flux, Mono}

@Controller("/books")
class BookController(bookRepository: BookRepository):

  // tag::create[]
  @Post("/")
  @Transactional
  def create(@Valid book: Book): Mono[Book] = Mono.from(bookRepository.save(book))
  // end::create[]

  // tag::read[]
  @Get("/")
  def all(): Flux[Book] = bookRepository.findAll() // <1>

  @Get("/{id}")
  def show(id: Long): Mono[Book] = bookRepository.findById(id) // <2>
  // end::read[]

  // tag::update[]
  @Put("/{id}")
  def update(id: Long, @Valid book: Book): Mono[Book] = Mono.from(bookRepository.update(book.copy(id = id)))
  // end::update[]

  // tag::delete[]
  @Delete("/{id}")
  def delete(id: Long): Mono[HttpResponse[?]] =
    Mono.from(bookRepository.deleteById(id))
      .map(deleted => if deleted.longValue > 0 then HttpResponse.noContent() else HttpResponse.notFound())
  // end::delete[]
