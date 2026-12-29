package example

import io.micronaut.data.annotation.search.{SearchField, SearchWeight, Searchable}
import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import io.micronaut.data.model.vector.Vector
import jakarta.persistence.Column
import org.jspecify.annotations.Nullable

// tag::entity[]
@MappedEntity
@Searchable(language = "english") // <1>
case class Book(
  @SearchField(weight = SearchWeight.HIGH, fuzzy = true) // <2>
  title: String,
  @SearchField // <3>
  description: String,
  author: String,
  @Nullable
  @Column(length = 3)
  embedding: Vector,
  @Id @GeneratedValue id: Long = 0
)
// end::entity[]
