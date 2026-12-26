package example.oracle

import example.{Account, AccountRawQueryRepository, AccountRepository}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest(transactional = false)
class AccountRepositorySpec(accountRepository: AccountRepository, rawQueryRepository: AccountRawQueryRepository):

  @Test
  def testReservationUpdate(): Unit =
    val id = accountRepository.save(Account("Current", 100)).id
    assertEquals(1, accountRepository.reserveIncrementBalance(id, 25))
    assertEquals(1, rawQueryRepository.reserveBalance(id, -5))
    assertEquals(120L, accountRepository.findById(id).orElseThrow().balance)
