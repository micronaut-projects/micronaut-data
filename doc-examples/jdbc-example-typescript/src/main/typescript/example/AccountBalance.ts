import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { long } from "micronaut";

@MappedEntity
export class AccountBalance {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(public balance: bigint) {
    }
}
