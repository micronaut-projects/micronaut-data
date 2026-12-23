import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { NamingStrategies } from "java:io.micronaut.data.model.naming";
import type { long } from "micronaut";

// tag::namingStrategy[]
@MappedEntity({ namingStrategy: NamingStrategies.Raw })
export class CountryRegion {
// end::namingStrategy[]
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(public name: string) {
    }
// tag::namingStrategy[]
    // ...
}
// end::namingStrategy[]
