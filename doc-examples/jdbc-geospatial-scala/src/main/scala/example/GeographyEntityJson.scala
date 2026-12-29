package example

import io.micronaut.data.annotation.{GeneratedValue, Id, Index, MappedEntity, MappedProperty, Srid}
import io.micronaut.data.model.geo.{MultiPoint, Point}
import org.jspecify.annotations.Nullable

// tag::get[]
@MappedEntity
case class GeographyEntityJson(
  @Srid(Srid.ETRS_89)
  @Index(columns = Array("location"))
  @MappedProperty(value = "location", definition = "geography not null")
  point: Point,

  @Nullable
  @MappedProperty(definition = "geography")
  multiPoint: MultiPoint,

  @Id @GeneratedValue id: Long = 0
)
// end::get[]
