package example

import example.PersonRepository.{ageIsLessThan, nameEquals}
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification.not
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{Test, TestInstance}

import java.util
import scala.compiletime.uninitialized

@MicronautTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PersonRepositorySpec extends CosmosEmulator:

  @Inject
  var personRepository: PersonRepository = uninitialized

  @Test
  def testSpecifications(): Unit =
    personRepository.saveAll(util.List.of(Person("Denis", 13), Person("Josh", 22)))
    assertEquals("Denis", personRepository.findOne(nameEquals("Denis")).orElseThrow().name)
    assertEquals(2, personRepository.count(ageIsLessThan(30)))
    assertEquals(1, personRepository.count(ageIsLessThan(30).and(not(nameEquals("Denis")))))
    assertEquals(1, personRepository.deleteAll(nameEquals("Denis")))
    assertEquals(1, personRepository.count())
