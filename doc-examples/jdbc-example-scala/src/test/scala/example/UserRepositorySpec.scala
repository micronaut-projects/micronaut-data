package example

import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.Test

import java.util

@MicronautTest
class UserRepositorySpec @Inject() (
  userRepository: UserRepository,
  userRepositoryWithWhere: UserRepositoryWithWhere
):

  @Test
  def testSoftDelete(): Unit =
    val users = userRepository.saveAll(util.List.of(User(0, "Fred"), User(0, "Bob"), User(0, "Joe")))
    val fred = users.get(0)
    val joe = users.get(2)

    userRepository.deleteById(joe.id)

    assertEquals(2, userRepository.count())
    assertTrue(userRepository.existsById(fred.id))
    assertFalse(userRepository.existsById(joe.id))
    assertEquals(List("Joe"), userRepository.findDisabled().map(_.userName))
    assertEquals(userRepository.findDisabled(), userRepositoryWithWhere.findAll())
