import { GeneratedValue, Id, Index, MappedEntity, MappedProperty, Srid } from "java:io.micronaut.data.annotation";
import { MultiPoint, Point } from "java:io.micronaut.data.model.geo";
import type { long } from "micronaut";

// tag::get[]
@MappedEntity
export class GeographyEntityJson {
    // end::get[]
    @Id
    @GeneratedValue
    id: long | null = null;

    // tag::get[]
    constructor(
        @Srid(Srid.ETRS_89)
        @Index({ columns: ["location"] })
        @MappedProperty({ value: "location", definition: "geography not null" })
        public point: Point,
        @MappedProperty({ definition: "geography" })
        public multiPoint: MultiPoint | null = null
    ) {
    }
}
// end::get[]
