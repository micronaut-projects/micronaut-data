package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotNull, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized

@MicronautTest
class BookRepositorySpec:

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
    var book = bookRepository.save(Book("The Stand", 1000))
    // end::save[]
    val id = book.id
    assertNotNull(id)

    // Read: Read a book from the database
    // tag::read[]
    book = bookRepository.findById(id).orElse(null)
    // end::read[]
    assertEquals(Book("The Stand", 1000, id), book)
    assertEquals(book, bookRepository.find("The Stand"))
    assertEquals(List(book), abstractBookRepository.findByTitle("The Stand"))

    // Update: Update the book and save it again
    // tag::update[]
    bookRepository.update(book.id, "Changed")
    // end::update[]
    assertEquals(Book("Changed", 1000, id), bookRepository.findById(id).orElseThrow())

    // Delete: Delete the book
    // tag::delete[]
    bookRepository.deleteById(id)
    // end::delete[]
    assertEquals(0, bookRepository.count())

  @Test
  def testDto(): Unit =
    bookRepository.save(Book("The Shining", 400))
    assertEquals(BookDTO("The Shining", 400), bookRepository.findOne("The Shining"))

  @Test
  def testUpdateReturning(): Unit =
    val book = bookRepository.save(Book("The Shining", 400))
    assertEquals(401, bookRepository.incrementPagesAfter(book.id).pages)

  @Test
  def testCustomQueries(): Unit =
    bookRepository.saveAll(util.List.of(Book("The Stand", 1000), Book("The Shining", 400), Book("Pet Cemetery", 400)))
    assertEquals(List("The Shining", "The Stand"), bookRepository.customFind("The.*").map(_.title))
    assertEquals(List(BookDTO("The Shining", 400), BookDTO("The Stand", 1000)), bookRepository.customAggregate("The.*"))

    bookRepository.customDelete("The.*")
    assertTrue(bookRepository.customFind("The.*").isEmpty)
    assertEquals(1, bookRepository.count())

  @Test
  def testCustomUpdate(): Unit =
    bookRepository.saveAll(util.List.of(Book("The Stand", 1000), Book("Carrie", 200)))
    bookRepository.customUpdate("^The")

    assertEquals(100, bookRepository.find("The Stand").pages)
    assertEquals(200, bookRepository.find("Carrie").pages)
