package example

import io.micronaut.data.model.search.SearchResults
import io.micronaut.data.repository.reactive.{ReactorCrudRepository, ReactorSearchRepository}
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository
import reactor.core.publisher.{Flux, Mono}

// tag::reactive[]
@ElasticsearchRepository
trait ReactiveBookRepository extends ReactorCrudRepository[Book, String], ReactorSearchRepository[Book, String]: // <1>

  def searchBySearch(query: String): Mono[SearchResults[Book]] // <2>

  def findByTitleSearch(query: String): Flux[Book] // <3>
// end::reactive[]
