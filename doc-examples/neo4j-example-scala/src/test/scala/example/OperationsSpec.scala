package example

import io.micronaut.data.neo4j.operations.Neo4jRepositoryOperations
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, Test}

import java.util
import scala.compiletime.uninitialized

@MicronautTest(transactional = false)
class OperationsSpec extends Neo4jTest:

  @Inject
  var operations: Neo4jRepositoryOperations = uninitialized

  @Inject
  var personRepository: PersonRepository = uninitialized

  @AfterEach
  def cleanup(): Unit = personRepository.deleteAll()

  @Test
  def testExecuteQuery(): Unit =
    personRepository.save(Person("Keanu Reeves", 1964))

    // tag::executeQuery[]
    val rows = operations.executeQuery("MATCH (p:Person) RETURN p.name AS name", util.Map.of()) // <1>

    val people = operations.executeQuery("MATCH (p:Person) RETURN p", util.Map.of(), classOf[Person]) // <2>
    // end::executeQuery[]

    assertEquals("Keanu Reeves", rows.get(0).get("name"))
    assertEquals("Keanu Reeves", people.get(0).name)

  @Test
  def testEncoder(): Unit =
    // tag::encode[]
    val price = Money(BigDecimal("9.99"), "EUR")

    val rows = operations.executeQuery("RETURN $price.currency AS currency", util.Map.of("price", price)) // <1>
    // end::encode[]

    assertEquals("EUR", rows.get(0).get("currency"))
