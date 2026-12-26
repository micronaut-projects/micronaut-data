package example

import io.micronaut.data.neo4j.operations.Neo4jReactorRepositoryOperations
import io.micronaut.data.neo4j.transaction.Neo4jReactorTransactionOperations
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.transaction.TransactionDefinition
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized

@MicronautTest(transactional = false)
class ReactiveMovieRepositorySpec extends Neo4jTest:

  @Inject
  var movieRepository: ReactiveMovieRepository = uninitialized

  @Inject
  var movieService: ReactiveMovieService = uninitialized

  @Inject
  var transactionOperations: Neo4jReactorTransactionOperations = uninitialized

  @Inject
  var reactiveOperations: Neo4jReactorRepositoryOperations = uninitialized

  @AfterEach
  def cleanup(): Unit = movieRepository.deleteAll().block()

  @Test
  def testReactive(): Unit =
    // tag::reactive[]
    val titles = movieRepository.saveAll(util.List.of( // <1>
        Movie("The Matrix", "Welcome to the Real World", 1999),
        Movie("Speed", "Get ready for rush hour", 1994)
      ))
      .thenMany(movieRepository.findByReleasedGreaterThan(1995)) // <2>
      .map(_.title)
      .collectList()
      .block() // <3>
    // end::reactive[]

    assertEquals(util.List.of("The Matrix"), titles)

  @Test
  def testTransactions(): Unit =
    val count = movieService.saveAndCount(Movie("The Matrix", "Welcome to the Real World", 1999)).block()

    // tag::transactionOperations[]
    val saved = transactionOperations.withTransaction(TransactionDefinition.DEFAULT, status => // <1>
      movieRepository.saveAll(util.List.of(Movie("Speed", "Get ready for rush hour", 1994)))
    ).collectList().block()
    // end::transactionOperations[]

    assertEquals(1L, count)
    assertEquals(1, saved.size)
    assertEquals(2L, movieRepository.count().block())

  @Test
  def testReactiveQuery(): Unit =
    movieRepository.save(Movie("Speed", "Get ready for rush hour", 1994)).block()

    // tag::reactiveQuery[]
    val movies = reactiveOperations.executeQuery("MATCH (m:Movie) RETURN m", util.Map.of(), classOf[Movie]) // <1>
      .collectList()
      .block()
    // end::reactiveQuery[]

    assertEquals("Speed", movies.get(0).title)
