package example

import io.micronaut.data.model.Pageable
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util

@MicronautTest(transactional = false)
class BookRepositorySpec(bookRepository: BookRepository):

  @AfterEach
  def cleanup(): Unit = bookRepository.deleteAll().block()

  @Test
  def testCrud(): Unit =
    // Create: Save a new book
    // tag::save[]
    var book = Book("The Stand", 1000)
    bookRepository.save(book).block()
    // end::save[]
    val id = book.id
    assertNotEquals(0L, id)

    // Read: Read a book from the database
    // tag::read[]
    book = bookRepository.findById(id).block()
    // end::read[]
    assertEquals("The Stand", book.title)
    assertEquals(1L, bookRepository.count().block())

    // Update: Update the book and save it again
    // tag::update[]
    bookRepository.findByIdAndUpdate(id, foundBook => foundBook.title = "Changed").block()
    // end::update[]
    assertEquals("Changed", bookRepository.findById(id).block().title)

    bookRepository.update(id, 900).block()
    assertEquals(900, bookRepository.find("Changed").block().pages)

    // Delete: Delete the book
    // tag::delete[]
    bookRepository.deleteById(id).block()
    // end::delete[]
    assertEquals(0L, bookRepository.count().block())

  @Test
  def testPageable(): Unit =
    bookRepository.saveAll(util.List.of(
      Book("The Stand", 1000), Book("The Shining", 600), Book("The Power of the Dog", 500), Book("The Border", 700),
      Book("Along Came a Spider", 300), Book("A Game of Thrones", 900)
    )).`then`().block()

    val slice = bookRepository.list(Pageable.from(0, 3)).block()
    assertEquals(3, slice.getNumberOfElements)
    assertEquals(3, bookRepository.findByPagesGreaterThan(500, Pageable.from(0, 3)).collectList().block().size)

    val page = bookRepository.findByTitleLike("The%", Pageable.from(0, 3)).block()
    assertEquals(3, page.getNumberOfElements)
    assertEquals(4L, page.getTotalSize)

  @Test
  def testDto(): Unit =
    bookRepository.save(Book("The Shining", 400)).block()
    assertEquals(BookDTO("The Shining", 400), bookRepository.findOne("The Shining").block())
