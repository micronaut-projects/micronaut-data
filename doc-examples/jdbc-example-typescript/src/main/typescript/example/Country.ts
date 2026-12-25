import { AutoPopulated, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import { UUID } from "java:java.util";
import { CountryRegion } from "./CountryRegion";

// tag::country[]
@MappedEntity
export class Country {
    @Id
    @AutoPopulated
    uuid: UUID | null = null;

    @Relation(Relation.Kind.ONE_TO_MANY)
    regions: CountryRegion[] | null = null;

    constructor(public name: string) {
    }
}
// end::country[]
