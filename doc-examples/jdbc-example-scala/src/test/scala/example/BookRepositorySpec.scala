package example

import io.micronaut.context.BeanContext
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.{CursoredPageable, Pageable, Sort}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized
import scala.jdk.CollectionConverters.*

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

  // tag::metadata[]
  @Inject
  var beanContext: BeanContext = uninitialized

  @Test
  def testAnnotationMetadata(): Unit =
    val query = beanContext.getBeanDefinition(classOf[BookRepository]) // <1>
      .getRequiredMethod("find", classOf[String]) // <2>
      .getAnnotationMetadata
      .stringValue(classOf[Query]) // <3>
      .orElse(null)

    assertEquals( // <4>
      "SELECT book_.`id`,book_.`title`,book_.`pages` FROM `book` book_ WHERE (book_.`title` = ?)",
      query
    )
  // end::metadata[]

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
    val page = // <1>
      bookRepository.find(CursoredPageable.from(5, Sort.of(Sort.Order.asc("title"))))
    val page2 = bookRepository.find(page.nextPageable) // <2>
    val pageByPagesBetween = // <3>
      bookRepository.findByPagesBetween(400, 700, Pageable.from(0, 3))
    val pageByTitleStarts = // <4>
      bookRepository.findByTitleStartingWith("The", CursoredPageable.from(3, Sort.unsorted()))
    // end::cursored-pageable[]

    assertEquals(5, page.getNumberOfElements)
    assertEquals(3, page2.getNumberOfElements)
    assertEquals(3, pageByPagesBetween.getNumberOfElements)
    assertEquals(3, pageByTitleStarts.getNumberOfElements)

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

  @Test
  def testOneToManyCustomQuery(): Unit =
    bookRepository.save(
      Book(0, "Dummy Book", 20, util.Set.of(Review(null, "Anonymous", "Lorem Ipsum"), Review(null, "Member", "Interesting")))
    )
    val books = bookRepository.searchBooksByTitle("Dummy Book")
    assertEquals(1, books.size)
    assertEquals("Dummy Book", books.head.title)
    assertEquals(Set("Anonymous", "Member"), books.head.reviews.asScala.map(_.reviewer))
