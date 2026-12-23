import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import { NamingStrategies } from "java:io.micronaut.data.model.naming";
import type { long } from "micronaut";
import { Country } from "./Country";

// tag::namingStrategy[]
@MappedEntity({ namingStrategy: NamingStrategies.Raw })
export class CountryRegion {
// end::namingStrategy[]
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public name: string,
        @Relation(Relation.Kind.MANY_TO_ONE) public country: Country | null
    ) {
    }
// tag::namingStrategy[]
    // ...
}
// end::namingStrategy[]
