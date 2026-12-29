package example

import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows}
import org.junit.jupiter.api.{AfterEach, Test}

import scala.compiletime.uninitialized

@MicronautTest(transactional = false)
class ArticleRepositorySpec extends Neo4jTest:

  @Inject
  var articleRepository: ArticleRepository = uninitialized

  @AfterEach
  def cleanup(): Unit = articleRepository.deleteAll()

  @Test
  def testOptimisticLocking(): Unit =
    // tag::optimisticLocking[]
    articleRepository.save(Article("graphs", "Graphs", "Ada")) // <1>

    val first = articleRepository.findById("graphs").orElseThrow()
    val second = articleRepository.findById("graphs").orElseThrow()

    articleRepository.update(first.copy(title = "Graph databases")) // <2>

    assertThrows(
      classOf[OptimisticLockException],
      () => articleRepository.update(second.copy(title = "Graphs everywhere")) // <3>
    )
    // end::optimisticLocking[]

    assertEquals(Article("graphs", "Graph databases", "Ada", 1L), articleRepository.findById("graphs").orElseThrow())
    assertEquals(List("graphs"), articleRepository.findByAuthor("Ada").map(_.slug))
