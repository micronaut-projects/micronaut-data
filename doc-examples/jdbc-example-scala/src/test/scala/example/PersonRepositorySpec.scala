package example

import example.PersonRepository.Specifications.{ageIsLessThan, longNameEquals, nameEquals, setNewName}
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification.{not, where}
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import scala.jdk.CollectionConverters.*

@MicronautTest
class PersonRepositorySpec @Inject() (personRepository: PersonRepository):

  @BeforeEach
  def beforeEach(): Unit =
    personRepository.saveAll(util.List.of(
      Person(0, "Denis", 13, "Denis The Team Lead"),
      Person(0, "Josh", 22, "Josh PM")
    ))

  @AfterEach
  def afterEach(): Unit = personRepository.deleteAll()

  @Test
  def testFind(): Unit =
    // tag::find[]
    val denis = personRepository.findOne(nameEquals("Denis")).orElse(null)

    val josh = personRepository.findOne(longNameEquals("Josh PM")).orElse(null)

    val countAgeLess30 = personRepository.count(ageIsLessThan(30))

    val countAgeLess20 = personRepository.count(ageIsLessThan(20))

    val countAgeLess30NotDenis = personRepository.count(ageIsLessThan(30).and(not(nameEquals("Denis"))))

    val people = personRepository.findAll(where(nameEquals("Denis").or(nameEquals("Josh"))))
    // end::find[]

    assertEquals("Denis The Team Lead", denis.longName)
    assertEquals("Josh PM", josh.longName)
    assertEquals(2, countAgeLess30)
    assertEquals(1, countAgeLess20)
    assertEquals(1, countAgeLess30NotDenis)
    assertEquals(2, people.size)

  @Test
  def testDelete(): Unit =
    assertEquals(Set("Denis", "Josh"), names())

    // tag::delete[]
    val recordsDeleted = personRepository.deleteAll(where(nameEquals("Denis")))
    // end::delete[]

    assertEquals(1, recordsDeleted)
    assertEquals(Set("Josh"), names())

  @Test
  def testUpdate(): Unit =
    assertEquals(Set("Denis", "Josh"), names())

    // tag::update[]
    val recordsUpdated = personRepository.updateAll(setNewName("Steven").where(nameEquals("Denis")))
    // end::update[]

    assertEquals(1, recordsUpdated)
    assertEquals(Set("Steven", "Josh"), names())

  private def names(): Set[String] =
    personRepository.findAll().asScala.map(_.name).toSet
