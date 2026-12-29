package example

import io.micronaut.data.annotation.Query
import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.repository.{CrudRepository, SearchRepository}
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository

// tag::repository[]
@ElasticsearchRepository
trait BookRepository extends CrudRepository[Book, String], SearchRepository[Book, String]: // <1>

  def findByTitleSearch(query: String): List[Book] // <2>

  def searchByTitleSearchAll(query: String): SearchResults[Book] // <3>

  def findByDescriptionSearchPhrase(query: String): List[Book] // <4>

  def findByTitleSearchPrefix(query: String): List[Book] // <5>

  def findBySearchAndAuthor(query: String, author: String): List[Book] // <6>
  // end::repository[]

  // tag::native[]
  @Query("""{"query": {"bool": {"must": {"match": {"title": ":title"}}, "filter": {"term": {"author": ":author"}}}}}""")
  def titleMatchesBy(title: String, author: String): SearchResults[Book]
  // end::native[]
