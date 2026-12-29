package example

import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.http.annotation.Header
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.{Inject, Named}
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse}
import org.junit.jupiter.api.{AfterEach, Test}

import javax.sql.DataSource
import scala.util.Using

@MicronautTest(transactional = false)
class BookJdbcDatasourceMultiTenancySpec @Inject() (
  fooBookClient: FooBookClient,
  barBookClient: BarBookClient,
  @Named("foo") fooDataSource: DataSource,
  @Named("bar") barDataSource: DataSource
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
    // And: There is no books in BAR tenant
    assertEquals(0, barBookClient.findAll().size)
    // And: JDBC client validates previous steps
    assertEquals(1, getBooksCount(fooDataSource))
    assertEquals(0, getBooksCount(barDataSource))

    // When: Delete all BARs
    barBookClient.deleteAll()
    // Then: FOOs aren't deletes
    assertEquals(1, fooBookClient.findAll().size)

    // When: Delete all FOOs
    fooBookClient.deleteAll()
    // Then: BARs aren deletes
    assertEquals(0, fooBookClient.findAll().size)

  private def getBooksCount(dataSource: DataSource): Long =
    val target = dataSource match
      case delegating: DelegatingDataSource => delegating.getTargetDataSource
      case other => other
    Using.Manager { use =>
      val connection = use(target.getConnection)
      val statement = use(connection.prepareStatement("select count(*) from book"))
      val resultSet = use(statement.executeQuery())
      resultSet.next()
      resultSet.getLong(1)
    }.get

// tag::clients[]

@Header(name = "tenantId", value = "foo")
@Client("/books")
trait FooBookClient extends BookClient

@Header(name = "tenantId", value = "bar")
@Client("/books")
trait BarBookClient extends BookClient

// end::clients[]
