package example

import io.micronaut.data.r2dbc.operations.R2dbcOperations
import io.micronaut.http.annotation.{Get, Post, Put}
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}
import reactor.core.publisher.{Flux, Mono}

import java.util

@MicronautTest(transactional = false)
class BookControllerTest @Inject() (
  bookClient: BookClient,
  authorClient: AuthorClient,
  operations: R2dbcOperations,
  authorRepository: AuthorRepository,
  bookRepository: BookRepository
):

  @BeforeEach
  def setupData(): Unit =
    // tag::programmatic-tx[]
    Flux.from(operations.withTransaction(status =>
      Flux.from(authorRepository.save(Author(0, "Stephen King")))
        .flatMap(author =>
          bookRepository.saveAll(util.List.of(
            Book(0, "The Stand", 1000, author),
            Book(0, "The Shining", 400, author)
          ))
        )
        .thenMany(Flux.from(authorRepository.save(Author(0, "James Patterson"))))
        .flatMap(author => bookRepository.save(Book(0, "Along Came a Spider", 300, author)))
        .`then`()
    )).collectList.block()
    // end::programmatic-tx[]

    // tag::programmatic-tx-status[]
    Flux.from(operations.withTransaction(status => // <1>
      Flux.from(authorRepository.save(Author(0, "Michael Crichton")))
        .flatMap(author =>
          operations.withTransaction(status, s => // <2>
            bookRepository.saveAll(util.List.of(
              Book(0, "Jurassic Park", 300, author),
              Book(0, "Disclosure", 400, author)
            ))
          )
        )
    )).collectList.block()
    // end::programmatic-tx-status[]

  @AfterEach
  def cleanup(): Unit =
    Flux.from(bookRepository.deleteAll()).blockLast()
    Flux.from(authorRepository.deleteAll()).blockLast()

  @Test
  def testListBooks(): Unit =
    val books = bookClient.list()
    assertEquals(5, books.size)
    assertEquals(Set("Stephen King", "James Patterson", "Michael Crichton"), books.map(_.author.name).toSet)

  @Test
  def testCreateAndUpdate(): Unit =
    val author = Mono.from(authorRepository.save(Author(0, "Donald Knuth"))).block()
    val book = bookClient.create(Book(0, "Volume 1", 600, author))
    assertEquals("Volume 1", bookRepository.findById(book.id).block().title)

    bookClient.update(book.id, Book(0, "Volume 1", 650, author))
    assertEquals(650, bookRepository.findById(book.id).block().pages)
    assertEquals(author, authorClient.get(author.id))

@Client("/books")
trait BookClient:

  @Get("/")
  def list(): List[Book]

  @Post("/")
  def create(book: Book): Book

  @Put("/{id}")
  def update(id: Long, book: Book): Book

@Client("/authors")
trait AuthorClient:

  @Get("/{id}")
  def get(id: Long): Author
