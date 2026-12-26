package example

import io.micronaut.data.annotation.search.{SearchField, SearchWeight, Searchable}
import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

// tag::entity[]
@MappedEntity("books")
@Searchable(language = "english") // <1>
case class Book(
  @SearchField(weight = SearchWeight.HIGH) // <2>
  title: String,
  @SearchField // <3>
  description: String,
  author: String,
  @Id @GeneratedValue id: String = null
)
// end::entity[]
