package example

import io.micronaut.data.event.PersistenceEventException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.validation.ConstraintViolationException
import org.junit.jupiter.api.Assertions.{assertEquals, assertThrows}
import org.junit.jupiter.api.Test

import java.nio.charset.StandardCharsets
import java.time.MonthDay
import java.util.Base64

@MicronautTest(transactional = false)
class AccountSpec @Inject() (accountRepository: AccountRepository):

  @Test
  def testEncodePassword(): Unit =
    val account = Account("bob", "foo")
    account.paymentDay = MonthDay.of(3, 5)
    accountRepository.save(account)

    assertEquals("foo", String(Base64.getDecoder.decode(account.password), StandardCharsets.UTF_8))
    assertEquals(MonthDay.of(3, 5), accountRepository.findById(account.id).orElseThrow().paymentDay)

  @Test
  def testUsernameIsValidated(): Unit =
    val error = assertThrows(classOf[PersistenceEventException], () => accountRepository.save(Account("Bob!", "foo")))
    assertEquals("Invalid username", error.getCause.getCause.getMessage)

  @Test
  def testIdIsValidated(): Unit =
    assertThrows(classOf[ConstraintViolationException], () => accountRepository.findById(-1))
