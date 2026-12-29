package example

import io.micronaut.data.graph.annotation.{Direction, PathDirection, PathLimit}
import io.micronaut.data.graph.model.{GraphPath, GraphRelationship}
import io.micronaut.data.neo4j.annotation.Neo4jRepository
import io.micronaut.data.repository.CrudRepository

import java.util.{Optional, UUID}

@Neo4jRepository
trait PersonRepository extends CrudRepository[Person, UUID]:

  def findByName(name: String): Optional[Person]

  def findByKnowsName(name: String): List[Person]

  // tag::paths[]
  def findShortestPath(from: Person, to: Person): Optional[GraphPath[Person]] // <1>

  def findShortestPathByFollows(from: UUID, to: UUID, @PathLimit maxDepth: Int): Optional[GraphPath[Person]] // <2>

  @PathLimit(4)
  def findAllPathsByFollows(from: Person, to: Person): List[GraphPath[Person]] // <3>

  def existsPathByFollows(from: Person, to: Person): Boolean // <4>
  // end::paths[]

  // tag::pathOptions[]
  def findShortestPathByFollowsBetweenName(from: String, to: String, @PathLimit maxDepth: Int): Optional[GraphPath[Person]] // <1>

  @PathLimit(4)
  @PathDirection(Direction.UNDIRECTED) // <2>
  def existsPathByFollowsBetweenName(from: String, to: String): Boolean
  // end::pathOptions[]

  // tag::pathDirection[]
  @PathLimit(4)
  def hasPathByFollows(from: Person, to: Person, @PathDirection direction: Direction): Boolean // <1>
  // end::pathDirection[]

  // tag::relationships[]
  def findRelationships(from: Person, to: Person): List[GraphRelationship[Person, Person]]

  def countRelationshipsByFollows(): Long
  // end::relationships[]
