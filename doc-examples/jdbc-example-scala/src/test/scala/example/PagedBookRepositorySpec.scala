package example

import io.micronaut.data.model.{Pageable, Sort}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import scala.jdk.CollectionConverters.*

@MicronautTest
class PagedBookRepositorySpec @Inject() (bookRepository: PagedBookRepository):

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
  def testExplicitQueryPagination(): Unit =
    // tag::explicit-usage[]
    val pageable = Pageable.from(1, 2, Sort.of(Sort.Order.desc("pages"))) // <1>
    val page = bookRepository.findLongBooks(500, pageable) // <2>
    val slice = bookRepository.sliceLongBooks(500, pageable) // <3>
    val list = bookRepository.listLongBooks(500, Pageable.from(0, 3)) // <4>
    val sorted = bookRepository.listLongBooksSorted(500, Sort.of(Sort.Order.asc("title"))) // <5>
    // end::explicit-usage[]

    assertEquals(5, page.getTotalSize)
    assertEquals(3, page.getTotalPages)
    assertEquals(List("A Game of Thrones", "The Border"), titles(page.getContent))
    assertEquals(List("A Game of Thrones", "The Border"), titles(slice.getContent))
    assertEquals(3, list.size)
    assertEquals(
      List("A Clash of Kings", "A Game of Thrones", "The Border", "The Shining", "The Stand"),
      sorted.map(_.title)
    )

  @Test
  def testNativeQueryPagination(): Unit =
    // tag::native-usage[]
    val page = bookRepository.searchByTitle(
      "The%",
      Pageable.from(0, 3, Sort.of(Sort.Order.asc("b.pages"))) // <1>
    )
    // end::native-usage[]

    assertEquals(4, page.getTotalSize)
    assertEquals(2, page.getTotalPages)
    assertTrue(page.hasNext)
    assertEquals(List("The Power of the Dog", "The Shining", "The Border"), titles(page.getContent))

    val last = bookRepository.searchByTitle("The%", page.nextPageable)
    assertEquals(List("The Stand"), titles(last.getContent))
    assertFalse(last.hasNext)

  private def titles(books: util.List[Book]): List[String] = books.asScala.map(_.title).toList
