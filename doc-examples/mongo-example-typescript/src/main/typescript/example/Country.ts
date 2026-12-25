import { GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import { ObjectId } from "java:org.bson.types";
import { CountryRegion } from "./CountryRegion";

// tag::country[]
@MappedEntity // <1>
export class Country {
    @Id
    @GeneratedValue
    id: ObjectId | null = null; // <2>

    @Relation({ value: Relation.Kind.ONE_TO_MANY, cascade: Relation.Cascade.ALL })
    regions: CountryRegion[] | null = null; // <3>

    constructor(public name: string) { // <4>
    }
}
// end::country[]
