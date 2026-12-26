package example

import io.micronaut.data.model.Pageable
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotNull}
import org.junit.jupiter.api.{AfterEach, Test, TestInstance}

import java.util
import scala.compiletime.uninitialized

@MicronautTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookRepositorySpec extends CosmosEmulator:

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
    var book = Book("The Stand", 1000, ItemPrice(200))
    book = bookRepository.insert(book)
    // end::save[]
    val id = book.id
    assertNotNull(id)
    assertNotNull(book.createdDate)
    assertNotNull(book.updatedDate)
    assertEquals(ItemPrice(200), book.itemPrice)

    // Read: Read a book from the database
    // tag::read[]
    book = bookRepository.findById(id).orElse(null)
    // end::read[]
    assertEquals("The Stand", book.title)
    assertEquals(ItemPrice(200), book.itemPrice)
    assertEquals(1, bookRepository.count())

    // Update: Update the book and save it again
    // tag::update[]
    bookRepository.update(book.id, "Changed")
    // end::update[]
    assertEquals("Changed", bookRepository.findById(id).orElseThrow().title)
    assertEquals(List(id), abstractBookRepository.findByTitle("Changed").map(_.id))

    // Delete: Delete the book
    // tag::delete[]
    bookRepository.deleteById(id)
    // end::delete[]
    assertEquals(0, bookRepository.count())

  @Test
  def testPageable(): Unit =
    bookRepository.insertAll(util.List.of(
      Book("The Stand", 1000), Book("The Shining", 600), Book("The Border", 700), Book("Along Came a Spider", 300)
    ))
    assertEquals(3, bookRepository.list(Pageable.from(0, 3)).getNumberOfElements)
    assertEquals(3, bookRepository.findByPagesGreaterThan(500, Pageable.from(0, 3)).size)

  @Test
  def testDto(): Unit =
    bookRepository.insert(Book("The Shining", 400))
    assertEquals(BookDTO("The Shining", 400), bookRepository.findOne("The Shining"))
