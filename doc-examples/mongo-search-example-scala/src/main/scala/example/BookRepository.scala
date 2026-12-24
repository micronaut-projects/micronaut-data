package example

import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.mongodb.annotation.MongoRepository
import io.micronaut.data.repository.{CrudRepository, SearchRepository}

// tag::repository[]
@MongoRepository
trait BookRepository extends CrudRepository[Book, String], SearchRepository[Book, String]: // <1>

  def findByTitleSearch(query: String): List[Book] // <2>

  def searchByTitleSearchAll(query: String): SearchResults[Book] // <3>

  def findByDescriptionSearchPhrase(query: String): List[Book] // <4>

  def findBySearchAndAuthor(query: String, author: String): List[Book] // <5>
// end::repository[]
