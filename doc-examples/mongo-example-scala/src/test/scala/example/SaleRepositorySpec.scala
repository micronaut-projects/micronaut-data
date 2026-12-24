package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotNull, assertTrue}
import org.junit.jupiter.api.{AfterEach, Test}

@MicronautTest
class SaleRepositorySpec @Inject() (
  productRepository: ProductRepository,
  saleRepository: SaleRepository,
  manufacturerRepository: ManufacturerRepository
):

  @AfterEach
  def cleanup(): Unit =
    saleRepository.deleteAll()
    productRepository.deleteAll()

  @Test
  def testReadWriteCustomType(): Unit =
    val apple = manufacturerRepository.save("Apple")
    val macBook = productRepository.save(Product("MacBook", apple))
    assertEquals(List("Apple"), productRepository.list().map(_.manufacturer.name))

    val saved = saleRepository.save(Sale(macBook, Quantity(1)))
    assertNotNull(saved.id)

    val sale = saleRepository.findById(saved.id).orElseThrow()
    assertEquals(Quantity(1), sale.quantity)
    assertEquals("Apple", sale.product.manufacturer.name)
    assertTrue(saleRepository.findByQuantity(Quantity(1)).isPresent)
