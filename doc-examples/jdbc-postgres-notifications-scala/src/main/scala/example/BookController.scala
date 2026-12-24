package example

import io.micronaut.http.annotation.{Controller, Get}

@Controller("/books")
class BookController(catalog: BookCatalog):

  @Get("/{id}")
  def find(id: Long): Option[Book] = catalog.find(id)
