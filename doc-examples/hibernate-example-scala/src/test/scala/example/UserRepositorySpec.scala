package example

import io.micronaut.context.annotation.Property
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.transaction.TransactionOperations
import jakarta.inject.Inject
import org.hibernate.Session
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import java.util.concurrent.atomic.AtomicLong
import scala.util.Using

@MicronautTest
@Property(name = "jpa.default.properties.hibernate.hbm2ddl.auto", value = "create-drop")
class UserRepositorySpec @Inject() (
  userRepository: UserRepository,
  transactionOperations: TransactionOperations[Session]
):

  @BeforeEach
  def setup(): Unit = userRepository.deleteAll()

  @AfterEach
  def tearDown(): Unit = userRepository.deleteAll()

  @Test
  def testSoftDelete(): Unit =
    val joe = User("Joe")
    val fred = User("Fred")
    val bob = User("Bob")

    userRepository.saveAll(util.List.of(fred, bob, joe))
    userRepository.deleteById(joe.id)

    assertEquals(2, userRepository.count())
    assertTrue(userRepository.existsById(fred.id))
    assertFalse(userRepository.existsById(joe.id))
    assertEquals(List("Joe"), userRepository.findDisabled().map(_.name))

  @Test
  def testStreaming(): Unit =
    val total = 500_000L
    seedUsers(total)

    // tag::stream_and_count[]
    val entityCount = transactionOperations.executeRead { status =>
      val session = status.getConnection
      // Execute query with annotated FetchSize
      Using.resource(userRepository.listAll()) { users =>
        val n = AtomicLong()
        users
          .peek { user =>
            session.detach(user)
            if n.incrementAndGet() % 50_000 == 0 then session.clear()
          }
          .count()
      }
    }
    // end::stream_and_count[]
    assertEquals(total, entityCount)

  private def seedUsers(count: Long): Unit =
    // Execute via Hibernate Session to avoid requiring @Connectable on DataSource
    transactionOperations.executeWrite { status =>
      status.getConnection
        .createNativeMutationQuery(
          "INSERT INTO users(id, name, enabled) SELECT x, 'Name ' || x, true FROM SYSTEM_RANGE(0, ?)"
        )
        .setParameter(1, count - 1)
        .executeUpdate()
    }
