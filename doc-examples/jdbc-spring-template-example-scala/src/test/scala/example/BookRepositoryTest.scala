package example

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util

@MicronautTest
@Property(name = "datasources.default.name", value = "mydb")
@Property(name = "datasources.default.transactionManager", value = "springJdbc")
class BookRepositoryTest(bookRepository: AbstractBookRepository):

  @AfterEach
  def cleanup(): Unit = bookRepository.deleteAll()

  @Test
  def testBooksJdbcTemplate(): Unit =
    bookRepository.saveAll(util.List.of(Book("The Stand", 1000), Book("The Shining", 600), Book("The Border", 700)))

    val result = bookRepository.findByTitle("The Shining")
    assertEquals(List(("The Shining", 600)), result.map(book => (book.title, book.pages)))
    assertNotEquals(0L, result.head.id)
