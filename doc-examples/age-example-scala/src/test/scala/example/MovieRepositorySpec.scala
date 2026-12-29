package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, Test}

import java.util

@MicronautTest(transactional = false)
class MovieRepositorySpec(movieRepository: MovieRepository):

  @AfterEach
  def cleanup(): Unit = movieRepository.deleteAll()

  @Test
  def testSaveAndFind(): Unit =
    // tag::save[]
    val lana = Person("Lana Wachowski", 1965)
    movieRepository.save(Movie("The Matrix", 1999, util.List.of(lana))) // <1>
    movieRepository.save(Movie("The Matrix Reloaded", 2003, util.List.of(lana)))

    val directedByLana = movieRepository.findByDirectorsName("Lana Wachowski") // <2>
    // end::save[]

    assertEquals(2, directedByLana.size)
    assertEquals(List("The Matrix Reloaded"), movieRepository.findByReleasedGreaterThanOrderByReleased(2000).map(_.title))
