package example

import example.PersonRepository.Specifications.{ageIsLessThan, interestsContains, nameEquals, setNewName}
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification.{not, where}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import scala.jdk.CollectionConverters.*

@MicronautTest
class PersonRepositorySpec @Inject() (personRepository: PersonRepository, bookRepository: BookRepository):

  @BeforeEach
  def beforeEach(): Unit =
    personRepository.saveAll(util.List.of(
      Person("Denis", 13),
      Person("Josh", 22, util.List.of("sports", "music", "hiking"))
    ))

  @AfterEach
  def afterEach(): Unit = personRepository.deleteAll()

  @Test
  def testFind(): Unit =
    assertEquals(13, personRepository.findOne(nameEquals("Denis")).orElseThrow().age)
    assertEquals(2, personRepository.count(ageIsLessThan(30)))
    assertEquals(1, personRepository.count(ageIsLessThan(30).and(not(nameEquals("Denis")))))
    assertEquals(2, personRepository.findAll(where(nameEquals("Denis").or(nameEquals("Josh")))).size)

  @Test
  def testDelete(): Unit =
    assertEquals(1, personRepository.deleteAll(where(nameEquals("Denis"))))
    assertEquals(Set("Josh"), names())

  @Test
  def testUpdate(): Unit =
    assertEquals(1, personRepository.updateAll(setNewName("Steven").where(nameEquals("Denis"))))
    assertEquals(Set("Steven", "Josh"), names())

  @Test
  def testArrayContains(): Unit =
    assertEquals(List("Josh"), personRepository.findByInterestsCollectionContains("sports").map(_.name))
    assertTrue(personRepository.findByInterestsCollectionContains("flying").isEmpty)
    assertEquals(List("Josh"), personRepository.findAll(interestsContains("hiking")).asScala.map(_.name).toList)

  private def names(): Set[String] = personRepository.findAll().asScala.map(_.name).toSet
