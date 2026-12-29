package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{BeforeEach, Test}

@MicronautTest(transactional = false)
class ProductManagerSpec @Inject() (
  productManager: ProductManager,
  productRepository: ProductRepository,
  manufacturerRepository: ManufacturerRepository
):

  @BeforeEach
  def setupTest(): Unit =
    productRepository.deleteAll()
    manufacturerRepository.deleteAll()

  @Test
  def testProductManager(): Unit =
    val apple = manufacturerRepository.save("Apple")
    productManager.save("VR", apple)
    assertEquals("VR", productManager.find("VR").name)
