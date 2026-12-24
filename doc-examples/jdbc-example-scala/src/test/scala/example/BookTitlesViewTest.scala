package example

import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.runtime.config.SchemaGenerate
import io.micronaut.data.runtime.schema.SchemaContext
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.transaction.TransactionOperations
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.{AfterEach, Test}

import java.sql.Connection
import java.util
import scala.util.Using

@MicronautTest(transactional = false)
class BookTitlesViewTest @Inject() (
  bookRepository: BookRepository,
  transactionOperations: TransactionOperations[Connection],
  contributor: BookTitlesViewContributor
):

  @AfterEach
  def cleanup(): Unit = bookRepository.deleteAll()

  @Test
  def theContributedViewIsCreatedOverTheBookTable(): Unit =
    bookRepository.save(Book(0, "The Left Hand of Darkness", 300))
    val titles = transactionOperations.executeRead { status =>
      Using.Manager { use =>
        val statement = use(status.getConnection.prepareStatement("SELECT title FROM book_titles"))
        val resultSet = use(statement.executeQuery())
        Iterator.continually(resultSet).takeWhile(_.next()).map(_.getString(1)).toList
      }.get
    }
    assertTrue(titles.contains("The Left Hand of Darkness"))

  @Test
  def theContributorDoesNotApplyToADataSourceWithoutTheBookEntity(): Unit =
    val other = SchemaContext("other", Dialect.H2, null, SchemaGenerate.CREATE_DROP, util.List.of())
    assertTrue(contributor.buildCreateStatements(other, util.List.of()).isEmpty)
    assertTrue(contributor.buildDropStatements(other, util.List.of()).isEmpty)
