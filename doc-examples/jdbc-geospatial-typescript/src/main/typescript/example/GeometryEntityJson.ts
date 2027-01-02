import { GeneratedValue, Id, Index, MappedEntity, MappedProperty, Srid } from "java:io.micronaut.data.annotation";
import { MultiPoint, Point } from "java:io.micronaut.data.model.geo";
import type { long } from "micronaut";

// tag::get[]
@MappedEntity
export class GeometryEntityJson {
    // end::get[]
    @Id
    @GeneratedValue
    id: long | null = null;

    // tag::get[]
    constructor(
        @Srid(Srid.WEB_MERCATOR)
        @Index({ columns: ["location"] })
        @MappedProperty("location")
        public point: Point,
        public multiPoint: MultiPoint | null = null
    ) {
    }
}
// end::get[]
