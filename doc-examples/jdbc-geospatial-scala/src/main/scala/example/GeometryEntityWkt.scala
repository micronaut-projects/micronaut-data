package example

import io.micronaut.data.annotation.{GeneratedValue, Id, Index, MappedEntity, MappedProperty, Srid}
import io.micronaut.data.model.geo.{MultiPoint, Point}
import io.micronaut.data.model.runtime.convert.GeometryWktConverter
import org.jspecify.annotations.Nullable

// tag::get[]
@MappedEntity
case class GeometryEntityWkt(
  @Srid(Srid.WEB_MERCATOR)
  @Index(columns = Array("location"))
  @MappedProperty(value = "location", converter = classOf[GeometryWktConverter])
  point: Point,

  @Nullable
  @MappedProperty(converter = classOf[GeometryWktConverter])
  multiPoint: MultiPoint,

  @Id @GeneratedValue id: Long = 0
)
// end::get[]
