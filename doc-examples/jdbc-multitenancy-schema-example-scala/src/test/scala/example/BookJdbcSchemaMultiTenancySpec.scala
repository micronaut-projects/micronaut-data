package example

import io.micronaut.core.`type`.Argument
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.operations.JdbcSchemaHandler
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.Header
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertThrows}
import org.junit.jupiter.api.{AfterEach, Test}

import java.sql.Connection
import javax.sql.DataSource
import scala.util.Using

@MicronautTest(transactional = false)
class BookJdbcSchemaMultiTenancySpec @Inject() (
  fooBookClient: FooBookClient,
  barBookClient: BarBookClient,
  dataSource: DataSource,
  jdbcSchemaHandler: JdbcSchemaHandler,
  @Client("/") httpClient: HttpClient
):

  @AfterEach
  def cleanup(): Unit =
    fooBookClient.deleteAll()
    barBookClient.deleteAll()

  @Test
  def testRest(): Unit =
    // When: A book created in FOO tenant
    val book = fooBookClient.save("The Stand", 1000)
    assertFalse(book.id.isEmpty)
    // Then: The book exists in FOO tenant
    assertEquals("The Stand", fooBookClient.findOne(book.id).orElseThrow().title)
    // And: There is one book
    assertEquals(1, fooBookClient.findAll().size)
    // And: There are no books in BAR tenant
    assertEquals(0, barBookClient.findAll().size)
    // And: JDBC client validates previous steps
    assertEquals(1, getBooksCount("foo"))
    assertEquals(0, getBooksCount("bar"))

    // When: Delete all BARs
    barBookClient.deleteAll()
    // Then: FOOs aren't deleted
    assertEquals(1, fooBookClient.findAll().size)

    // When: Delete all FOOs
    fooBookClient.deleteAll()
    // Then: FOOs are deleted
    assertEquals(0, fooBookClient.findAll().size)

  @Test
  def invalidTenantIdCannotExecuteSql(): Unit =
    val payload = "PUBLIC; CREATE TABLE PWNED(id int); --"

    // The quoted schema does not exist, so the repository operation is expected to fail.
    assertThrows(
      classOf[HttpClientResponseException],
      () => httpClient.toBlocking.exchange(
        HttpRequest.GET[Any]("/books").header("tenantId", payload),
        Argument.listOf(classOf[BookDto])
      )
    )

    assertEquals(0, getTableCount("PWNED"))

  private def getBooksCount(schemaName: String): Long =
    withConnection { connection =>
      jdbcSchemaHandler.useSchema(connection, Dialect.H2, schemaName)
      count(connection, "select count(*) from book")
    }

  private def getTableCount(tableName: String): Long =
    withConnection(count(_, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = ?", tableName))

  // Bypasses the tenant connection advice
  private def withConnection(query: Connection => Long): Long =
    val target = dataSource match
      case delegating: DelegatingDataSource => delegating.getTargetDataSource
      case other => other
    Using.resource(target.getConnection)(query)

  private def count(connection: Connection, sql: String, parameters: String*): Long =
    Using.resource(connection.prepareStatement(sql)) { statement =>
      for (parameter, i) <- parameters.zipWithIndex do statement.setString(i + 1, parameter)
      Using.resource(statement.executeQuery()) { resultSet =>
        resultSet.next()
        resultSet.getLong(1)
      }
    }

// tag::clients[]

@Header(name = "tenantId", value = "foo")
@Client("/books")
trait FooBookClient extends BookClient

@Header(name = "tenantId", value = "bar")
@Client("/books")
trait BarBookClient extends BookClient

// end::clients[]
