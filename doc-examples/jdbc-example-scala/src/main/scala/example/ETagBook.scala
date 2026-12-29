package example

import io.micronaut.data.annotation.sql.{ETagValue, ETaggable, GeneratedETag}
import io.micronaut.data.annotation.{Embeddable, GeneratedValue, Id, MappedEntity, Relation}
import org.jspecify.annotations.Nullable

// tag::generated-etag[]
@MappedEntity("etag_book")
@ETaggable
case class ETagBook(
  @Id @GeneratedValue id: Long = 0,
  title: String,
  @Relation(Relation.Kind.EMBEDDED) bookDetails: BookDetails,
  @GeneratedETag @Nullable etag: String
)

@Embeddable
case class BookDetails(pages: Int, @ETagValue(exclude = true) chapters: Int)
// end::generated-etag[]
