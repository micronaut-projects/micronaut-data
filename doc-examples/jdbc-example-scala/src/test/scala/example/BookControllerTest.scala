package example

import io.micronaut.core.`type`.Argument
import io.micronaut.data.model.{Page, Sort}
import io.micronaut.http.HttpRequest
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class BookControllerTest @Inject() (@Client("/") client: HttpClient, bookRepository: PagedBookRepository):

  @BeforeEach
  def setup(): Unit =
    bookRepository.saveAll(util.List.of(
      Book(0, "The Stand", 1000),
      Book(0, "The Shining", 600),
      Book(0, "The Power of the Dog", 500),
      Book(0, "The Border", 700),
      Book(0, "Along Came a Spider", 300),
      Book(0, "Pet Cemetery", 400),
      Book(0, "A Game of Thrones", 900),
      Book(0, "A Clash of Kings", 1100)
    ))

  @AfterEach
  def cleanup(): Unit = bookRepository.deleteAll()

  @Test
  def testPageableBinding(): Unit =
    // tag::request[]
    val page: Page[BookSummary] = client.toBlocking.retrieve(
      HttpRequest.GET("/books?page=1&size=3&sort=pages,desc&sort=title"), // <1>
      Argument.of(classOf[Page[BookSummary]], classOf[BookSummary]) // <2>
    )
    // end::request[]

    assertEquals(8, page.getTotalSize)
    assertEquals(3, page.getTotalPages)
    assertEquals(1, page.getPageNumber)
    assertEquals(3, page.getSize)
    assertEquals(util.List.of(Sort.Order.desc("pages"), Sort.Order.asc("title")), page.getPageable.getOrderBy)
    assertEquals(
      List("The Border", "The Shining", "The Power of the Dog"),
      page.getContent.asScala.map(_.title).toList
    )
