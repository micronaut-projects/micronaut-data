package example

import io.micronaut.data.annotation.ApproximateSearch
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.vector.search.{Score, ScoringFunction, SearchResults}
import io.micronaut.data.repository.CrudRepository

@JdbcRepository(dialect = Dialect.ORACLE)
trait DocumentEmbeddingRepository extends CrudRepository[DocumentEmbedding, Long]:

  // Example showing vector as a parameter
  def save(embedding: Vector): DocumentEmbedding

  def findTop2ByEmbeddingNear(vec: Vector, maxDistance: Double): List[DocumentEmbedding]

  def searchByEmbeddingNear(vector: Vector, maxDistance: Score, function: ScoringFunction): SearchResults[DocumentEmbedding]

  // tag::approximate[]
  @ApproximateSearch(targetAccuracy = 90)
  def searchTop5ByEmbeddingNear(vector: Vector, maxDistance: Double): SearchResults[DocumentEmbedding]
  // end::approximate[]
