package example

import io.micronaut.http.annotation.{Controller, Get}
import reactor.core.publisher.{Flux, Mono}

@Controller("/authors")
class AuthorController(repository: AuthorRepository):

  @Get
  def all(): Flux[Author] = repository.findAll() // <1>

  @Get("/{id}")
  def get(id: Long): Mono[Author] = repository.findById(id) // <2>
