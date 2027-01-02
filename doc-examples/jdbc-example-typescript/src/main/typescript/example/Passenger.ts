import { GeneratedValue, Id, Index, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

// tag::upsert-entity[]
@MappedEntity
@Index({ columns: "email", unique: true })
export class Passenger {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    id: long | null = null;

    constructor(
        readonly email: string,
        public firstName: string,
        public lastName: string
    ) {
    }
}
// end::upsert-entity[]
