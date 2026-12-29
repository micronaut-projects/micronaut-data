package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, Test}

import java.util

@MicronautTest(transactional = false)
class MovieRepositorySpec(movieRepository: MovieRepository):

  @AfterEach
  def cleanup(): Unit = movieRepository.deleteAll().block()

  @Test
  def testReactive(): Unit =
    // tag::reactive[]
    val lana = Person("Lana Wachowski", 1965)
    val directedByLana = movieRepository.saveAll(util.List.of( // <1>
        Movie("The Matrix", 1999, util.List.of(lana)),
        Movie("The Matrix Reloaded", 2003, util.List.of(lana))
      ))
      .thenMany(movieRepository.findByDirectorsName("Lana Wachowski")) // <2>
      .collectList()
      .block() // <3>
    // end::reactive[]

    assertEquals(2, directedByLana.size)
    assertEquals(
      util.List.of("The Matrix Reloaded"),
      movieRepository.findByReleasedGreaterThanOrderByReleased(2000).map(_.title).collectList().block()
    )
