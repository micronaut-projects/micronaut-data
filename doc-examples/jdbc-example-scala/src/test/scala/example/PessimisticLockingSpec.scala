package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, Test}

import java.math.BigInteger
import java.util.concurrent.Executors
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

@MicronautTest(transactional = false)
class PessimisticLockingSpec @Inject() (
  accountBalanceRepository: AccountBalanceRepository,
  productLockingRepository: ProductLockingRepository,
  manufacturerRepository: ManufacturerRepository
):

  @AfterEach
  def cleanup(): Unit =
    accountBalanceRepository.deleteAll()
    productLockingRepository.deleteAll()
    manufacturerRepository.deleteAll()

  @Test
  def concurrentUpdatesDoNotLoseWrites(): Unit =
    val id = accountBalanceRepository.save(AccountBalance(0, BigInteger.valueOf(100))).id
    val executor = Executors.newFixedThreadPool(4)
    try
      given ExecutionContext = ExecutionContext.fromExecutor(executor)
      val updates = Seq.fill(20)(Future(accountBalanceRepository.addToBalance(id, BigInteger.TEN)))
      Await.result(Future.sequence(updates), 1.minute)
    finally executor.shutdown()

    assertEquals(BigInteger.valueOf(300), accountBalanceRepository.findById(id).orElseThrow().balance)

  @Test
  def findMethodsForUpdate(): Unit =
    val apple = manufacturerRepository.save("Apple")
    val macBook = productLockingRepository.save(Product(0, "MacBook", apple))
    productLockingRepository.save(Product(0, "iPhone", apple))

    val found = productLockingRepository.findByIdForUpdate(macBook.id).orElseThrow()
    assertEquals("Apple", found.manufacturer.name)
    assertEquals(List("MacBook", "iPhone"), productLockingRepository.findAllOrderByNameForUpdate().map(_.name))
    assertEquals(List("iPhone"), productLockingRepository.findByNameForUpdate("iPhone").map(_.name))
