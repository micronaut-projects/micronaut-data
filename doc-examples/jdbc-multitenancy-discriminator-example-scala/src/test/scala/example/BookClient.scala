package example

import io.micronaut.http.annotation.{Delete, Get, Post}
import io.micronaut.http.client.annotation.Client

import java.util.Optional

@Client("/books")
trait BookClient:

  @Post
  def save(title: String, pages: Int): BookDto

  @Get("/{id}")
  def findOne(id: String): Optional[BookDto]

  @Get
  def findAll(): Seq[BookDto]

  @Get("/withoutTenancy")
  def findAllWithoutTenancy(): Seq[BookDto]

  @Delete
  def deleteAll(): Unit
