package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertNull}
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
    val saved = productManager.save("VR", apple)
    assertEquals("VR", productRepository.findById(saved.id).orElseThrow().name)
    assertEquals(Some("VR"), productManager.find("VR").map(_.name))
    assertEquals(None, productManager.find("None"))

  @Test
  def testProductManagerUsingRepo(): Unit =
    val apple = manufacturerRepository.save("Apple")
    productManager.saveUsingRepo("Watch", apple)
    val product = productManager.findUsingRepo("Watch")
    assertEquals("Watch", product.name)
    assertEquals("Apple", product.manufacturer.name)
    assertNull(productManager.findUsingRepo("None"))
