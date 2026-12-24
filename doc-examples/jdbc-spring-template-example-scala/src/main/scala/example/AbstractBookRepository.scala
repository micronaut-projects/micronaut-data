package example

import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import jakarta.transaction.Transactional
import org.springframework.jdbc.core.{JdbcTemplate, RowMapper}

import javax.sql.DataSource
import scala.jdk.CollectionConverters.*

// tag::clazz[]
@JdbcRepository(dialect = Dialect.H2)
abstract class AbstractBookRepository(dataSource: DataSource) extends CrudRepository[Book, Long]: // <1>

  private val jdbcTemplate = JdbcTemplate(DelegatingDataSource.unwrapDataSource(dataSource)) // <2>

  @Transactional
  def findByTitle(title: String): List[Book] =
    val toBook: RowMapper[Book] = (row, _) => Book(row.getString("title"), row.getInt("pages"), row.getLong("id"))
    jdbcTemplate.query("SELECT * FROM Book AS book WHERE book.title = ?", toBook, title).asScala.toList // <3>
// end::clazz[]
