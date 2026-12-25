package example

import io.micronaut.http.annotation.{Controller, Get}
import io.micronaut.scheduling.TaskExecutors
import io.micronaut.scheduling.annotation.ExecuteOn

import java.util.Optional
import scala.jdk.OptionConverters.*

@Controller("/books")
@ExecuteOn(TaskExecutors.BLOCKING)
class BookController(catalog: BookCatalog):

  @Get("/{id}")
  def find(id: Long): Optional[Book] = catalog.find(id).toJava
