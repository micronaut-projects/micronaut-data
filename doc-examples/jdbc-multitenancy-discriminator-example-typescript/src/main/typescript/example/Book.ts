import { GeneratedValue, Id, MappedEntity, TenantId } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";

// tag::book[]
@MappedEntity
export class Book {
    @Id
    @GeneratedValue
    id: long | null = null;

    @TenantId
    tenant: string | null = null;

    constructor(public title: string, public pages: int) {
    }
}
// end::book[]
