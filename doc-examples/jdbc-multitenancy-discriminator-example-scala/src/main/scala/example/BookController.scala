package example

import io.micronaut.http.annotation.{Controller, Delete, Get, Post}
import io.micronaut.scheduling.TaskExecutors
import io.micronaut.scheduling.annotation.ExecuteOn

import java.util.Optional
import scala.jdk.CollectionConverters.*

@ExecuteOn(TaskExecutors.IO)
@Controller("/books")
class BookController(bookRepository: BookRepository):

  @Post
  def save(title: String, pages: Int): BookDto = BookDto.of(bookRepository.save(Book(0, title, pages)))

  @Get("/{id}")
  def findOne(id: Long): Optional[BookDto] = bookRepository.findById(id).map(BookDto.of(_))

  @Get
  def findAll(): Seq[BookDto] = bookRepository.findAll().asScala.map(BookDto.of).toSeq

  @Get("/withoutTenancy")
  def findAllWithoutTenancy(): Seq[BookDto] = bookRepository.findAll$WithoutTenancy().asScala.map(BookDto.of).toSeq

  @Delete
  def deleteAll(): Unit = bookRepository.deleteAll()
