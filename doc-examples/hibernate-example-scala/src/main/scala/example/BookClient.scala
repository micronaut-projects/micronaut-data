package example

import io.micronaut.data.model.Page
import io.micronaut.http.annotation.{Get, Post, QueryValue}
import io.micronaut.http.client.annotation.Client
import jakarta.validation.Valid

@Client("/books")
trait BookClient:

  @Get("/{title}")
  def findByTitleLike(
    title: String,
    @QueryValue page: Int,
    @QueryValue size: Int,
    @QueryValue(defaultValue = "title, desc") sort: String
  ): Page[Book]

  @Post("/")
  def save(@Valid book: Book): Book
