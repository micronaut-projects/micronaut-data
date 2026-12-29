package example

import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.vector.search.{Score, ScoringFunction}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.{assertArrayEquals, assertEquals, assertFalse, assertNotEquals, assertTrue}
import org.junit.jupiter.api.Test

@MicronautTest(transactional = false)
class DocumentEmbeddingRepositorySpec(repository: DocumentEmbeddingRepository):

  @Test
  def saveAndFetchEmbedding(): Unit =
    repository.deleteAll()

    val vec = Vector.of(0.1, 0.2, 0.3)
    val saved = repository.save(vec)
    assertNotEquals(0L, saved.id)

    val reloaded = repository.findById(saved.id).orElseThrow()
    assertEquals(saved.id, reloaded.id)
    assertEquals(java.lang.Double.TYPE, reloaded.embedding.getType)
    assertArrayEquals(Array(0.1, 0.2, 0.3), reloaded.embedding.toDoubleArray, 1e-6)

    repository.save(Vector.of(0.15, 0.2, 0.25))
    repository.save(Vector.of(0.9, 0.1, 0.1))

    val near = repository.findTop2ByEmbeddingNear(vec, 2.0)
    assertEquals(2, near.size)
    assertTrue(near.exists(_.id == saved.id))

    val scored = repository.searchByEmbeddingNear(vec, Score(2.0), ScoringFunction.COSINE)
    assertFalse(scored.results.isEmpty)

    val approximate = repository.searchTop5ByEmbeddingNear(vec, 2.0)
    assertEquals(3, approximate.results.size)
    assertEquals(saved.id, approximate.results.get(0).entity.id)
