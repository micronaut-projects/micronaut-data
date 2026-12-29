package example

import io.micronaut.context.BeanContext
import io.micronaut.context.annotation.Property
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.Pageable
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized

@MicronautTest
@Property(name = "datasources.default.name", value = "mydb")
@Property(name = "jpa.default.properties.hibernate.hbm2ddl.auto", value = "create-drop")
class BookRepositorySpec:

  // tag::inject[]
  @Inject
  var bookRepository: BookRepository = uninitialized
  // end::inject[]

  @Inject
  var abstractBookRepository: AbstractBookRepository = uninitialized

  // tag::metadata[]
  @Inject
  var beanContext: BeanContext = uninitialized

  @Test
  def testAnnotationMetadata(): Unit =
    val query = beanContext.getBeanDefinition(classOf[BookRepository]) // <1>
      .getRequiredMethod("find", classOf[String]) // <2>
      .getAnnotationMetadata.stringValue(classOf[Query]) // <3>
      .orElse(null)

    assertEquals( // <4>
      "SELECT book_ FROM example.Book AS book_ WHERE (book_.title = :p1)",
      query
    )
  // end::metadata[]

  @AfterEach
  def cleanup(): Unit = bookRepository.deleteAll()

  @Test
  def testCrud(): Unit =
    // Create: Save a new book
    // tag::save[]
    var book = Book()
    book.title = "The Stand"
    book.pages = 1000
    bookRepository.save(book)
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
    book.title = "Changed"
    bookRepository.save(book)
    // end::update[]
    book = bookRepository.findById(id).orElseThrow()
    assertEquals("Changed", book.title)
    // Partially update book via executeUpdate
    bookRepository.updatePages(id, 1200)
    book = bookRepository.findById(id).orElseThrow()
    assertEquals(1200, book.pages)

    // Delete: Delete the book
    // tag::delete[]
    bookRepository.deleteById(id)
    // end::delete[]
    assertEquals(0, bookRepository.count())

  @Test
  def testExpressions(): Unit =
    assertEquals(0, bookRepository.count())

    val book = Book("The Stand", 1000)
    bookRepository.insertCustomExp(book)

    assertEquals(0L, book.id) // Custom query doesn't update generated ID
    assertEquals(1, bookRepository.count())
    assertEquals("The StandABC", bookRepository.findAll().iterator.next().title) // Modified by expression

  @Test
  def testCustomQueries(): Unit =
    bookRepository.insertOne(Book("One", 100))
    bookRepository.insertMany(List(Book("Two", 200), Book("Three", 300)))
    assertEquals(List("One", "Three", "Two"), bookRepository.listOrderByTitle().map(_.title))
    assertEquals(List("Three", "Two"), bookRepository.findTitleByPagesGreaterThan(100).sorted)

    bookRepository.deleteOne(Book("One", 100))
    bookRepository.deleteMany(List(Book("Two", 200), Book("Three", 300)))
    assertEquals(0, bookRepository.count())

  @Test
  def testCustomUpdateQueries(): Unit =
    val ids = List("One", "Two", "Three").map(title => bookRepository.save(Book(title, 100)).id)

    bookRepository.updateOne(changed(ids(0), "First"))
    bookRepository.updateMany(List(changed(ids(1), "Second"), changed(ids(2), "Third")))

    assertEquals(List("First", "Second", "Third"), bookRepository.findTitleByPagesGreaterThan(0).sorted)

  private def changed(id: Long, title: String): Book =
    val book = Book(title, 100)
    book.id = id
    book

  @Test
  def testNativeQuery(): Unit =
    bookRepository.insertMany(List(Book("The Stand", 1000), Book("Pet Cemetery", 400))) // A native query does not see entities that are not flushed
    assertEquals(List("The Stand"), bookRepository.findNativeBooks("The%").map(_.title))

  @Test
  def testPageable(): Unit =
    // tag::saveall[]
    bookRepository.saveAll(util.List.of(
      Book("The Stand", 1000),
      Book("The Shining", 600),
      Book("The Power of the Dog", 500),
      Book("The Border", 700),
      Book("Along Came a Spider", 300),
      Book("Pet Cemetery", 400),
      Book("A Game of Thrones", 900),
      Book("A Clash of Kings", 1100)
    ))
    // end::saveall[]

    // tag::pageable[]
    val slice = bookRepository.list(Pageable.from(0, 3))
    val resultList = bookRepository.findByPagesGreaterThan(500, Pageable.from(0, 3))
    val page = bookRepository.findByTitleLike("The%", Pageable.from(0, 3))
    // end::pageable[]

    assertEquals(3, slice.getNumberOfElements)
    assertEquals(3, resultList.size)
    assertEquals(3, page.getNumberOfElements)
    assertEquals(4, page.getTotalSize)

    assertEquals(1, abstractBookRepository.findByTitle("The Shining").size)

  @Test
  def testDto(): Unit =
    bookRepository.save(Book("The Shining", 400))
    assertEquals(BookDTO("The Shining", 400), bookRepository.findOne("The Shining"))
