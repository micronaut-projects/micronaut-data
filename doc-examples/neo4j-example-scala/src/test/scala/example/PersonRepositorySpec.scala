package example

import io.micronaut.data.graph.annotation.Direction
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertFalse, assertTrue}
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import scala.compiletime.uninitialized
import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class PersonRepositorySpec extends Neo4jTest:

  @Inject
  var personRepository: PersonRepository = uninitialized

  private var fred: Person = uninitialized
  private var joe: Person = uninitialized

  @BeforeEach
  def setup(): Unit =
    fred = Person("Fred", 1970)
    joe = Person("Joe", 1973)
    val barney = Person("Barney", 1971)
    val wilma = Person("Wilma", 1972)
    fred.follows = util.List.of(barney, wilma)
    barney.follows = util.List.of(joe)
    wilma.follows = util.List.of(joe)
    personRepository.save(fred)

  @AfterEach
  def cleanup(): Unit = personRepository.deleteAll()

  @Test
  def testShortestPath(): Unit =
    // tag::shortestPath[]
    val path = personRepository.findShortestPath(fred, joe).orElseThrow()

    for segment <- path.segments.asScala do // <1>
      println(s"${segment.start.name} -> ${segment.end.name}")
    // end::shortestPath[]

    assertEquals(2, path.length)
    assertEquals("Fred", path.start.name)
    assertEquals("Joe", path.end.name)
    assertFalse(personRepository.findShortestPathByFollows(fred.id, joe.id, 1).isPresent)

  @Test
  def testAllPaths(): Unit =
    assertEquals(2, personRepository.findAllPathsByFollows(fred, joe).size)
    assertTrue(personRepository.existsPathByFollows(fred, joe))
    assertFalse(personRepository.existsPathByFollows(joe, fred))

  @Test
  def testRelationships(): Unit =
    val barney = personRepository.findByName("Barney").orElseThrow()
    assertEquals("FOLLOWS", personRepository.findRelationships(fred, barney).head.`type`)
    assertEquals(4, personRepository.countRelationshipsByFollows())

  @Test
  def testLabels(): Unit =
    // tag::labels[]
    val keanu = Person("Keanu Reeves", 1964)
    keanu.labels.add("Actor") // <1>
    personRepository.save(keanu)

    val labels = personRepository.findByName("Keanu Reeves").orElseThrow().labels // <2>
    // end::labels[]

    assertEquals(util.Set.of("Actor"), labels)

  @Test
  def testPathDirection(): Unit =
    // tag::pathDirection[]
    val follows = personRepository.hasPathByFollows(fred, joe, Direction.OUTGOING)

    val followedBy = personRepository.hasPathByFollows(joe, fred, Direction.INCOMING)
    // end::pathDirection[]

    assertTrue(follows)
    assertTrue(followedBy)
    assertFalse(personRepository.hasPathByFollows(joe, fred, Direction.OUTGOING))
    assertTrue(personRepository.hasPathByFollows(joe, fred, Direction.UNDIRECTED))

  @Test
  def testCascade(): Unit =
    // tag::cascade[]
    val keanu = personRepository.save(Person("Keanu Reeves", 1964)) // <1>

    val carrie = Person("Carrie-Anne Moss", 1967)
    carrie.knows = util.List.of(keanu) // <2>
    personRepository.save(carrie)
    // end::cascade[]

    assertEquals(List("Carrie-Anne Moss"), personRepository.findByKnowsName("Keanu Reeves").map(_.name))
    assertEquals(1964, personRepository.findByName("Keanu Reeves").orElseThrow().born)

  @Test
  def testPathOptions(): Unit =
    val path = personRepository.findShortestPathByFollowsBetweenName("Fred", "Joe", 3).orElseThrow()
    assertEquals("Joe", path.end.name)
    assertTrue(personRepository.existsPathByFollowsBetweenName("Joe", "Fred"))
