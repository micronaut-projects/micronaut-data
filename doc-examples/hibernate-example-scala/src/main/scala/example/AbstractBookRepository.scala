package example

import io.micronaut.data.annotation.Repository
import io.micronaut.data.repository.CrudRepository
import jakarta.persistence.EntityManager

import scala.jdk.CollectionConverters.*

@Repository
abstract class AbstractBookRepository(entityManager: EntityManager) extends CrudRepository[Book, Long]:

  def findByTitle(title: String): List[Book] =
    entityManager.createQuery("FROM Book book WHERE book.title = :title", classOf[Book])
      .setParameter("title", title)
      .getResultList.asScala.toList
