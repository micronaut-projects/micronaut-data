package example

import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.model.vector.search.Score
import io.micronaut.data.repository.{CrudRepository, SearchRepository}

// tag::repository[]
@JdbcRepository(dialect = Dialect.POSTGRES)
trait BookRepository extends CrudRepository[Book, Long], SearchRepository[Book, Long]: // <1>

  def findByTitleSearch(query: String): List[Book] // <2>

  def searchByTitleSearchAll(query: String): SearchResults[Book] // <3>

  def findByDescriptionSearchPhrase(query: String): List[Book] // <4>

  def findByTitleSearchPrefix(query: String): List[Book] // <5>

  def findBySearchAndAuthor(query: String, author: String): List[Book] // <6>

  def searchByTitleSearch(query: String, minScore: Score): SearchResults[Book] // <7>

  def findByTitleSearchFuzzy(query: String): List[Book] // <8>
// end::repository[]
