package example

import io.micronaut.data.annotation.{Join, Query}
import io.micronaut.data.graph.annotation.PathLimit
import io.micronaut.data.graph.model.{GraphPath, GraphRelationship}
import io.micronaut.data.model.{Page, Pageable}
import io.micronaut.data.neo4j.annotation.Neo4jRepository
import io.micronaut.data.repository.CrudRepository

import java.util.{Optional, UUID}

// tag::repository[]
@Neo4jRepository // <1>
trait MovieRepository extends CrudRepository[Movie, String]: // <2>
// end::repository[]

  // tag::finders[]
  def findByReleasedGreaterThanOrderByReleased(year: Int): List[Movie]

  def findByTitleContainsIgnoreCase(text: String): List[Movie]

  def countByReleasedLessThan(year: Int): Long

  def findByReleasedGreaterThan(year: Int, pageable: Pageable): Page[Movie]
  // end::finders[]

  // tag::traversal[]
  def findByDirectorsName(name: String): List[Movie] // <1>

  def findByRolesPersonName(name: String): List[Movie] // <2>
  // end::traversal[]

  // tag::join[]
  @Join("roles") // <1>
  @Join("directors")
  def findByTitle(title: String): Optional[Movie]
  // end::join[]

  // tag::nestedJoin[]
  @Join("directors")
  @Join("directors.follows") // <1>
  def findByReleased(year: Int): List[Movie]
  // end::nestedJoin[]

  // tag::projection[]
  def findTitleByReleasedGreaterThanOrderByTitle(year: Int): List[String]

  def findByReleasedBetween(from: Int, to: Int): List[MovieSummary]
  // end::projection[]

  // tag::crossType[]
  def findRelationshipsByDirectors(title: String, director: UUID): List[GraphRelationship[Person, Movie]] // <1>

  @PathLimit(3)
  def findAllPathsToPerson(title: String, person: UUID): List[GraphPath[Object]] // <2>

  @PathLimit(4)
  def findShortestPathToPersonBetweenTitleAndName(title: String, name: String): Optional[GraphPath[Object]] // <3>
  // end::crossType[]

  // tag::relationshipEntities[]
  def findRelationshipsByRoles(title: String, person: UUID): List[Role] // <1>
  // end::relationshipEntities[]

  // tag::query[]
  @Query("MATCH (m:Movie)<-[:ACTED_IN]-(p:Person) WHERE p.name = $name RETURN m ORDER BY m.released")
  def findMoviesActedInBy(name: String): List[Movie]

  @Query("MATCH (m:Movie {title: $title}) SET m.votes = coalesce(m.votes, 0) + 1")
  def vote(title: String): Unit
  // end::query[]
