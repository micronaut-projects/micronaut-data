package example

import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.model.vector.search.Score
import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.{CrudRepository, SearchRepository}

// tag::repository[]
@MongoRepository
trait ArticleRepository extends CrudRepository[Article, String], SearchRepository[Article, String]:

  def findByTitleSearch(query: String): List[Article] // <1>

  def findByTitleSearchPrefix(query: String): List[Article] // <2>

  def searchByBodySearchFuzzy(query: String): SearchResults[Article] // <3>

  def searchBySearch(query: String, minScore: Score): SearchResults[Article] // <4>

  def findBySearchAndAuthor(query: String, author: String): List[Article] // <5>

  def searchByEmbeddingNear(embedding: Vector, maxDistance: Score): SearchResults[Article] // <6>
// end::repository[]
