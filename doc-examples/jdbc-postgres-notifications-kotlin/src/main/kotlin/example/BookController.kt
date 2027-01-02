package example

import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.scheduling.TaskExecutors
import io.micronaut.scheduling.annotation.ExecuteOn
import java.util.Optional

@ExecuteOn(TaskExecutors.BLOCKING)
@Controller("/books")
class BookController(private val catalog: BookCatalog) {
    @Get("/{id}")
    fun find(id: Long): Optional<Book> = catalog.find(id)
}
