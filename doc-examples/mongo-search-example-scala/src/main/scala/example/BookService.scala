package example

import io.micronaut.data.model.search.SearchResults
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

  private def titles(results: SearchResults[Book]): List[String] =
    results.asScala.map(_.entity.title).toList
