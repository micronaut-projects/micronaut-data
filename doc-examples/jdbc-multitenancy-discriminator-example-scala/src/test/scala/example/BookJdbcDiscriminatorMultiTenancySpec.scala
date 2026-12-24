package example

import io.micronaut.http.annotation.Header
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse}
import org.junit.jupiter.api.{AfterEach, Test}

@MicronautTest(transactional = false)
class BookJdbcDiscriminatorMultiTenancySpec @Inject() (fooBookClient: FooBookClient, barBookClient: BarBookClient):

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
    // No tenancy repository methods returns all books
    assertEquals(1, barBookClient.findAllWithoutTenancy().size)
    assertEquals(1, fooBookClient.findAllWithoutTenancy().size)

    // When: Delete all BARs
    barBookClient.deleteAll()
    // Then: FOOs aren't deleted
    assertEquals(1, fooBookClient.findAll().size)

    // When: Delete all FOOs
    fooBookClient.deleteAll()
    // Then: FOOs are deleted
    assertEquals(0, fooBookClient.findAll().size)

// tag::clients[]

@Header(name = "tenantId", value = "foo")
@Client("/books")
trait FooBookClient extends BookClient

@Header(name = "tenantId", value = "bar")
@Client("/books")
trait BarBookClient extends BookClient

// end::clients[]
