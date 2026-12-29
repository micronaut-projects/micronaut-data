package example

import io.micronaut.data.annotation.{GeneratedValue, Id, Index, MappedEntity, MappedProperty, Srid}
import io.micronaut.data.model.geo.{MultiPoint, Point}
import org.jspecify.annotations.Nullable

// tag::get[]
@MappedEntity
case class GeometryEntityJson(
  @Srid(Srid.WEB_MERCATOR)
  @Index(columns = Array("location"))
  @MappedProperty("location")
  point: Point,

  @Nullable
  multiPoint: MultiPoint,

  @Id @GeneratedValue id: Long = 0
)
// end::get[]
