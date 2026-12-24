package example

import jakarta.persistence.{Entity, FetchType, GeneratedValue, Id, ManyToOne}

/** A book review.
  *
  * @param id The id
  * @param reviewer The reviewer name
  * @param content The book review content
  * @param book The reviewed book
  */
@Entity
case class Review(
  @GeneratedValue @Id id: java.lang.Long = null,
  reviewer: String,
  content: String,
  @ManyToOne(fetch = FetchType.LAZY) book: Book = null
)
