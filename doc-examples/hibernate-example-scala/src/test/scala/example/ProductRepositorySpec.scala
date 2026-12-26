package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{BeforeEach, Test}

import java.util
import java.util.concurrent.TimeUnit

@MicronautTest(transactional = false)
class ProductRepositorySpec @Inject() (
  productRepository: ProductRepository,
  productManager: ProductManager,
  manufacturerRepository: ManufacturerRepository
):

  @BeforeEach
  def setupTest(): Unit =
    productRepository.deleteAll()
    manufacturerRepository.deleteAll()
    val apple = manufacturerRepository.save("Apple")
    productRepository.saveAll(util.List.of(Product("MacBook", apple), Product("iPhone", apple)))

  @Test
  def testJoinSpec(): Unit =
    val list = productRepository.list()
    assertTrue(list.nonEmpty)
    assertTrue(list.forall(_.manufacturer.name == "Apple"))

  @Test
  def testEntityGraph(): Unit =
    val products = productRepository.findAll()
    assertEquals(2, products.size)
    products.forEach(product => assertEquals("Apple", product.manufacturer.name)) // Loaded, although the session is closed

  @Test
  def testAsync(): Unit =
    // tag::async[]
    val total = productRepository.findByNameContains("o")
      .thenCompose(product => productRepository.countByManufacturerName(product.manufacturer.name))
      .get(1000, TimeUnit.SECONDS)

    assertEquals(2, total)
    // end::async[]

  @Test
  def testReactive(): Unit =
    // tag::reactive[]
    val total = productRepository.queryByNameContains("o")
      .flatMap(product => productRepository.countDistinctByManufacturerName(product.manufacturer.name).toMaybe)
      .defaultIfEmpty(0L)
      .blockingGet()

    assertEquals(2, total)
    // end::reactive[]

  @Test
  def testProgrammaticTransactions(): Unit =
    val banana = manufacturerRepository.save("Banana")
    val watch = productManager.save("Watch", banana)
    assertEquals(watch.name, productManager.find("Watch").name)

  @Test
  def testFindCaseInsensitive(): Unit =
    assertEquals(1, productRepository.findByName("macbook", true, false).size)
    assertEquals(0, productRepository.findByName("macbook", false, false).size)
