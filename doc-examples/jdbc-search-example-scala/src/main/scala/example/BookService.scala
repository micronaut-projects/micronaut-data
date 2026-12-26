package example

import io.micronaut.data.model.Pageable
import io.micronaut.data.model.search.{MatchMode, SearchQuery, SearchResults}
import io.micronaut.data.model.vector.Vector
import jakarta.inject.Singleton

import scala.jdk.CollectionConverters.*

@Singleton
class BookService(bookRepository: BookRepository):

  def titlesMatching(query: String): List[String] =
    // tag::search[]
    val results = bookRepository.search(query) // <1>
    for hit <- results.asScala do
      val book = hit.entity // <2>
      val score = hit.score.value // <3>
    val hits = bookRepository.countHits(query) // <4>
    // end::search[]
    titles(results)

  def titlesContainingEveryWord(query: String): List[String] =
    // tag::searchQuery[]
    val searchQuery = SearchQuery.builder(query) // <1>
      .fields("title") // <2>
      .mode(MatchMode.ALL) // <3>
      .build()
    val results = bookRepository.search(searchQuery) // <4>
    val firstPage = bookRepository.search(searchQuery, Pageable.from(0, 10)) // <5>
    // end::searchQuery[]
    titles(results)

  def hybridTitles(query: String, embedding: Vector): List[String] =
    // tag::hybrid[]
    val searchQuery = SearchQuery.builder(query)
      .vector("embedding", embedding) // <1>
      .textWeight(1.0).vectorWeight(1.0).candidates(50) // <2>
      .build()
    val results = bookRepository.search(searchQuery)
    for hit <- results.asScala do
      val fusedScore = hit.score.value // <3>
    // end::hybrid[]
    titles(results)

  def highlightedTitles(query: String): List[String] =
    // tag::highlight[]
    val searchQuery = SearchQuery.builder(query)
      .highlight("title") // <1>
      .build()
    val fragments =
      for
        hit <- bookRepository.search(searchQuery).asScala
        fragment <- hit.highlights.get("title").asScala // <2>
      yield fragment
    // end::highlight[]
    fragments.toList

  private def titles(results: SearchResults[Book]): List[String] =
    results.asScala.map(_.entity.title).toList
