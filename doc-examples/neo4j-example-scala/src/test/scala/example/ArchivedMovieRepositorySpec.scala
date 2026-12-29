package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertFalse, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized

@MicronautTest(transactional = false)
class ArchivedMovieRepositorySpec extends Neo4jTest:

  @Inject
  var archivedMovieRepository: ArchivedMovieRepository = uninitialized

  @Inject
  var movieRepository: MovieRepository = uninitialized

  override def getProperties: util.Map[String, String] = util.Map.of(
    "neo4j.uri", EmbeddedNeo4j.boltUri,
    "micronaut.data.neo4j.drivers.archive.uri", EmbeddedNeo4j.archiveBoltUri
  )

  @AfterEach
  def cleanup(): Unit = archivedMovieRepository.deleteAll()

  @Test
  def testArchiveDriver(): Unit =
    archivedMovieRepository.save(Movie("Metropolis", "The mediator between head and hands must be the heart", 1927))
    assertTrue(archivedMovieRepository.existsById("Metropolis"))
    assertFalse(movieRepository.existsById("Metropolis"))
