package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNotEquals, assertTrue}
import org.junit.jupiter.api.Test

@MicronautTest
class SaleRepositorySpec @Inject() (
  productRepository: ProductRepository,
  saleRepository: SaleRepository,
  manufacturerRepository: ManufacturerRepository
):

  @Test
  def testReadWriteCustomType(): Unit =
    val apple = manufacturerRepository.save("Apple")
    val macBook = productRepository.save(Product(0, "MacBook", apple))

    val saved = saleRepository.save(Sale(0, macBook, Quantity(1)))
    assertNotEquals(0L, saved.id)
    assertEquals(1, saved.quantity.amount)

    val sale = saleRepository.findById(saved.id).orElseThrow()
    assertEquals(1, sale.quantity.amount)
    assertEquals("Apple", sale.product.manufacturer.name)
    assertTrue(saleRepository.findByQuantity(sale.quantity).isPresent)
