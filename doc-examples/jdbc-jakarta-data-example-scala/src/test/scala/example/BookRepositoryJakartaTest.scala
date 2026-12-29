package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.data.Sort
import jakarta.data.page.PageRequest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized

@MicronautTest(transactional = false)
class BookRepositoryJakartaTest:

  // tag::inject[]
  @Inject
  var bookRepository: BookRepository = uninitialized
  // end::inject[]

  @Inject
  var abstractBookRepository: AbstractBookRepository = uninitialized

  @AfterEach
  def cleanup(): Unit = bookRepository.deleteAll()

  @Test
  def testCrud(): Unit =
    // Create: Save a new book
    // tag::save[]
    var book = bookRepository.save(Book(0, "The Stand", 1000))
    // end::save[]

    val id = book.id
    assertNotEquals(0L, id)

    // Read: Read a book from the database
    // tag::read[]
    book = bookRepository.findById(id).orElse(null)
    // end::read[]
    assertEquals("The Stand", book.title)

    // Check the count
    assertEquals(1, bookRepository.count())
    assertTrue(bookRepository.findAll().iterator.hasNext)

    // Update: Update the book and save it again
    // tag::update[]
    bookRepository.update(book.id, "Changed")
    // end::update[]
    book = bookRepository.findById(id).orElseThrow()
    assertEquals("Changed", book.title)

    // Delete: Delete the book
    // tag::delete[]
    bookRepository.deleteById(id)
    // end::delete[]
    assertEquals(0, bookRepository.count())

  @Test
  def testPageable(): Unit =
    // tag::saveall[]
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
    // end::saveall[]

    // tag::pageable[]
    val slice = bookRepository.list(PageRequest.ofSize(3))
    val resultList = bookRepository.findByPagesGreaterThan(500, PageRequest.ofSize(3))
    val page = bookRepository.findByTitleLike("The%", PageRequest.ofSize(3))
    // end::pageable[]

    assertEquals(3, slice.numberOfElements)
    assertEquals(3, resultList.size)
    assertEquals(3, page.numberOfElements)
    assertEquals(2, page.totalPages)

    assertEquals(1, abstractBookRepository.findByTitle("The Shining").size)

  @Test
  def testCursoredPageable(): Unit =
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

    // tag::cursored-pageable[]
    val order: Sort[Object] = Sort.asc("title")
    val page = // <1>
      bookRepository.find(PageRequest.ofSize(5), order)
    val page2 = bookRepository.find(page.nextPageRequest, order) // <2>
    val pageByPagesBetween = // <3>
      bookRepository.findByPagesBetween(400, 700, PageRequest.ofSize(3))
    val pageByTitleStarts = // <4>
      bookRepository.findByTitleStartingWith("The", PageRequest.ofSize(3))
    // end::cursored-pageable[]

    assertEquals(5, page.numberOfElements)
    assertEquals(3, page2.numberOfElements)
    assertEquals(3, pageByPagesBetween.numberOfElements)
    assertEquals(3, pageByTitleStarts.numberOfElements)

  @Test
  def testDto(): Unit =
    bookRepository.save(Book(0, "The Shining", 400))
    assertEquals(BookDTO("The Shining", 400), bookRepository.findOne("The Shining"))

  @Test
  def testScalaResults(): Unit =
    bookRepository.persist(Book(0, "One", 100))
    bookRepository.persist("Two", 200)
    assertEquals(List("Two", "One"), bookRepository.listOrderByTitleDesc().map(_.title))
    assertEquals(List("Two"), bookRepository.findTitleByPagesGreaterThan(100))
    assertEquals(List("One"), bookRepository.listBooks("One").map(_.title))

  @Test
  def testExpressions(): Unit =
    bookRepository.insertCustomExp(Book(0, "The Stand", 1000))
    assertEquals(1, bookRepository.count())
    assertEquals("The StandABC", bookRepository.findAll().iterator.next().title) // Modified by expression
