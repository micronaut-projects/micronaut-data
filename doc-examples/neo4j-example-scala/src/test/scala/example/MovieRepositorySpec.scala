package example

import example.MovieSpecifications.{connectedTo, directedBy, releasedAfter, withRoles}
import io.micronaut.data.model.{Pageable, Sort}
import io.micronaut.data.neo4j.operations.Neo4jRepositoryOperations
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.{assertEquals, assertTrue}
import org.junit.jupiter.api.{AfterEach, BeforeEach, Test}

import java.util
import scala.compiletime.uninitialized
import scala.jdk.CollectionConverters.*

@MicronautTest(transactional = false)
class MovieRepositorySpec extends Neo4jTest:

  @Inject
  var movieRepository: MovieRepository = uninitialized

  @Inject
  var personRepository: PersonRepository = uninitialized

  @Inject
  var movieSpecificationRepository: MovieSpecificationRepository = uninitialized

  @Inject
  var operations: Neo4jRepositoryOperations = uninitialized

  @BeforeEach
  def setup(): Unit =
    // tag::save[]
    val keanu = Person("Keanu Reeves", 1964)
    val carrie = Person("Carrie-Anne Moss", 1967)
    val lana = Person("Lana Wachowski", 1965)

    val matrix = Movie("The Matrix", "Welcome to the Real World", 1999)
    matrix.roles = util.List.of(
      Role(util.List.of("Neo"), keanu),
      Role(util.List.of("Trinity"), carrie)
    )
    matrix.directors = util.List.of(lana)

    movieRepository.save(matrix) // <1>
    // end::save[]

    val reloaded = Movie("The Matrix Reloaded", "Free your mind", 2003)
    reloaded.roles = util.List.of(Role(util.List.of("Neo"), keanu))
    reloaded.directors = util.List.of(lana)
    movieRepository.save(reloaded)

    val speed = Movie("Speed", "Get ready for rush hour", 1994)
    speed.roles = util.List.of(Role(util.List.of("Jack Traven"), keanu))
    movieRepository.save(speed)

  @AfterEach
  def cleanup(): Unit =
    movieRepository.deleteAll()
    personRepository.deleteAll()

  @Test
  def testFinders(): Unit =
    // tag::find[]
    val recent = movieRepository.findByReleasedGreaterThanOrderByReleased(1995)

    val older = movieRepository.countByReleasedLessThan(2000)

    val page = movieRepository.findByReleasedGreaterThan(1990, Pageable.from(0, 2, Sort.of(Sort.Order.asc("title"))))
    // end::find[]

    assertEquals(List("The Matrix", "The Matrix Reloaded"), recent.map(_.title))
    assertEquals(2, older)
    assertEquals(3, page.getTotalSize)
    assertEquals(List("Speed", "The Matrix"), page.getContent.asScala.map(_.title).toList)
    assertEquals(2, movieRepository.findByTitleContainsIgnoreCase("matrix").size)

  @Test
  def testTraversal(): Unit =
    // tag::traverse[]
    val directedByLana = movieRepository.findByDirectorsName("Lana Wachowski")

    val withKeanu = movieRepository.findByRolesPersonName("Keanu Reeves")
    // end::traverse[]

    assertEquals(2, directedByLana.size)
    assertEquals(3, withKeanu.size)

  @Test
  def testJoin(): Unit =
    // tag::fetch[]
    val matrix = movieRepository.findByTitle("The Matrix").orElseThrow()

    val neo = matrix.roles.asScala.find(_.person.name == "Keanu Reeves").get
    // end::fetch[]

    assertEquals(util.List.of("Neo"), neo.roles)
    assertEquals("Lana Wachowski", matrix.directors.get(0).name)

  @Test
  def testNestedJoin(): Unit =
    val lilly = Person("Lilly Wachowski", 1967)
    lilly.follows.add(Person("Lana Wachowski", 1965))
    personRepository.save(lilly)
    val bound = Movie("Bound", "In the end, it's all about the money", 1996)
    bound.directors = util.List.of(lilly)
    movieRepository.save(bound)

    // tag::nestedFetch[]
    val fetched = movieRepository.findByReleased(1996).head
    val followed = fetched.directors.get(0).follows.get(0) // <1>
    // end::nestedFetch[]

    assertEquals("Lana Wachowski", followed.name)

  @Test
  def testProjections(): Unit =
    assertEquals(
      List("Speed", "The Matrix", "The Matrix Reloaded"),
      movieRepository.findTitleByReleasedGreaterThanOrderByTitle(1990)
    )
    assertEquals(
      Set(MovieSummary("Speed", 1994), MovieSummary("The Matrix", 1999)),
      movieRepository.findByReleasedBetween(1990, 2000).toSet
    )

  @Test
  def testPathsToPeople(): Unit =
    val keanu = personRepository.findByName("Keanu Reeves").orElseThrow()
    val lana = personRepository.findByName("Lana Wachowski").orElseThrow()

    // tag::crossType[]
    val directed = movieRepository.findRelationshipsByDirectors("The Matrix", lana.id).head
    val director = directed.from.name // <1>

    val path = movieRepository.findShortestPathToPersonBetweenTitleAndName("Speed", "Carrie-Anne Moss").orElseThrow()
    val end = path.end // <2>
    // end::crossType[]

    assertEquals("Lana Wachowski", director)
    assertEquals("The Matrix", directed.to.title)
    assertEquals(3, path.length)
    assertEquals("Carrie-Anne Moss", end.asInstanceOf[Person].name)
    assertTrue(path.start.isInstanceOf[Movie])
    assertEquals(1, movieRepository.findAllPathsToPerson("The Matrix", keanu.id).head.length)

  @Test
  def testRelationshipEntities(): Unit =
    val keanu = personRepository.findByName("Keanu Reeves").orElseThrow()

    // tag::relationshipEntities[]
    val role = movieRepository.findRelationshipsByRoles("The Matrix", keanu.id).head
    val characters = role.roles // <1>
    val actor = role.person // <2>
    // end::relationshipEntities[]

    assertEquals(util.List.of("Neo"), characters)
    assertEquals("Keanu Reeves", actor.name)

  @Test
  def testExplicitQueries(): Unit =
    movieRepository.vote("Speed")
    movieRepository.vote("Speed")
    val rows = operations.executeQuery("MATCH (m:Movie {title: $title}) RETURN m.votes AS votes", util.Map.of("title", "Speed"))
    assertEquals(2L, rows.get(0).get("votes"))
    assertEquals(
      List("Speed", "The Matrix", "The Matrix Reloaded"),
      movieRepository.findMoviesActedInBy("Keanu Reeves").map(_.title)
    )

  @Test
  def testSpecifications(): Unit =
    // tag::useSpecifications[]
    val recent = movieSpecificationRepository.findAll(releasedAfter(1995)) // <1>

    val byLana = movieSpecificationRepository.count(directedBy("Lana Wachowski")) // <2>
    // end::useSpecifications[]

    assertEquals(Set("The Matrix", "The Matrix Reloaded"), recent.asScala.map(_.title).toSet)
    assertEquals(2, byLana)

  @Test
  def testGraphCriteria(): Unit =
    // tag::useGraphCriteria[]
    val withCast = movieSpecificationRepository.count(withRoles()) // <1>

    val nearSpeed = movieSpecificationRepository.findAll(connectedTo("Speed", 2)) // <2>
    // end::useGraphCriteria[]

    assertEquals(3, withCast)
    assertEquals(Set("The Matrix", "The Matrix Reloaded"), nearSpeed.asScala.map(_.title).toSet)
