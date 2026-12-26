package example

import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.notification.DefaultChangeEvent
import io.micronaut.data.notification.ChangeOperation
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.junit5.annotation.{MicronautTest, TestResourcesScope}
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows}
import org.junit.jupiter.api.Test

import javax.sql.DataSource
import scala.util.Using

@MicronautTest(transactional = false)
@TestResourcesScope("postgres-book-notifications-scala")
class BookNotificationTest(
  dataSource: DataSource,
  catalog: BookCatalog,
  repository: BookRepository,
  events: ChangeEventRecorder,
  @Client("/") client: HttpClient
):

  @Test
  def migrationsAndExternalChangesMaintainTheCatalog(): Unit =
    assertEquals(Some(Book(1, "Present before startup")), catalog.find(1))
    assertEquals("Present before startup", client.toBlocking.retrieve("/books/1", classOf[Book]).title)
    val missing = assertThrows(classOf[HttpClientResponseException], () => client.toBlocking.retrieve("/books/42"))
    assertEquals(HttpStatus.NOT_FOUND, missing.getStatus)

    run("INSERT INTO public.book VALUES (2, 'Inserted externally')")
    assertEvent(ChangeOperation.INSERT)
    assertEquals(Some(Book(2, "Inserted externally")), catalog.find(2))

    run("UPDATE public.book SET id = 3, title = 'Updated externally' WHERE id = 2")
    assertEvent(ChangeOperation.UPDATE)
    assertEquals(None, catalog.find(2))
    assertEquals(Some(Book(3, "Updated externally")), catalog.find(3))

    run("DELETE FROM public.book WHERE id = 3")
    assertEvent(ChangeOperation.DELETE)
    assertEquals(None, catalog.find(3))

    run("TRUNCATE public.book")
    assertEvent(ChangeOperation.INVALIDATE)
    assertEquals(None, catalog.find(1))

  @Test
  def terminatedCatalogReadsFromTheDatabase(): Unit =
    val isolated = BookCatalog(repository)
    run("INSERT INTO public.book VALUES (99, 'Database value')")
    assertEvent(ChangeOperation.INSERT)
    assertEquals(None, isolated.find(99))

    isolated.changed(DefaultChangeEvent(ChangeOperation.TERMINATED, null, null))
    assertEquals(Some(Book(99, "Database value")), isolated.find(99))

    run("DELETE FROM public.book WHERE id = 99")
    assertEvent(ChangeOperation.DELETE)

  private def assertEvent(operation: ChangeOperation): Unit =
    assertEquals(Some(operation), events.poll().map(_.operation))

  private def run(sql: String): Unit =
    Using.resource(DelegatingDataSource.unwrapDataSource(dataSource).getConnection) { connection =>
      Using.resource(connection.createStatement())(_.execute(sql))
    }
