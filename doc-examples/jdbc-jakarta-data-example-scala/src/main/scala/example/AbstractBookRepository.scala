package example

import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.jdbc.runtime.JdbcOperations
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import jakarta.transaction.Transactional

import scala.jdk.CollectionConverters.*

@JdbcRepository(dialect = Dialect.H2)
abstract class AbstractBookRepository(jdbcOperations: JdbcOperations) extends CrudRepository[Book, Long]:

  @Transactional
  def findByTitle(title: String): List[Book] =
    val sql = "SELECT * FROM Book AS book WHERE book.title = ?"
    jdbcOperations.prepareStatement(
      sql,
      statement =>
        statement.setString(1, title)
        val resultSet = statement.executeQuery()
        jdbcOperations.entityStream(resultSet, classOf[Book]).iterator.asScala.toList
    )
