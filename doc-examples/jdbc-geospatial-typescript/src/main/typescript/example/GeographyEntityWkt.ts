import { GeneratedValue, Id, Index, MappedEntity, MappedProperty, Srid } from "java:io.micronaut.data.annotation";
import { MultiPoint, Point } from "java:io.micronaut.data.model.geo";
import { GeometryWktConverter } from "java:io.micronaut.data.model.runtime.convert";
import type { long } from "micronaut";

// tag::get[]
@MappedEntity
export class GeographyEntityWkt {
    // end::get[]
    @Id
    @GeneratedValue
    id: long | null = null;

    // tag::get[]
    constructor(
        @Srid(Srid.ETRS_89)
        @Index({ columns: ["location"] })
        @MappedProperty({ value: "location", converter: GeometryWktConverter, definition: "geography not null" })
        public point: Point,
        @MappedProperty({ converter: GeometryWktConverter, definition: "geography" })
        public multiPoint: MultiPoint | null = null
    ) {
    }
}
// end::get[]
