package example

import io.micronaut.data.annotation.search.{SearchField, SearchWeight, Searchable}
import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}
import io.micronaut.data.model.vector.Vector
import io.micronaut.data.mongodb.annotation.MongoSearchIndex
import jakarta.persistence.Column
import org.jspecify.annotations.Nullable

// tag::entity[]
@MappedEntity
@Searchable(language = "english") // <1>
@MongoSearchIndex(name = "articles") // <2>
case class Article(
  @SearchField(weight = SearchWeight.HIGH) // <3>
  title: String,
  @SearchField
  body: String,
  author: String,
  @Nullable
  @Column(length = 3) // <4>
  embedding: Vector,
  @Id @GeneratedValue id: String = null
)
// end::entity[]
