package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity, TenantId}

// tag::book[]
@MappedEntity
case class Book(
  @Id @GeneratedValue id: Long = 0,
  title: String,
  pages: Int,
  @TenantId tenant: String = null
)
// end::book[]
