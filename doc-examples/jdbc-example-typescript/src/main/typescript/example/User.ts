import { GeneratedValue, Id, MappedEntity, Where } from "java:io.micronaut.data.annotation";
import { NamingStrategies } from "java:io.micronaut.data.model.naming";
import type { long } from "micronaut";

@MappedEntity({ value: "users", namingStrategy: NamingStrategies.Raw })
@Where("@.userEnabled = true") // <1>
export class User {
    @Id
    @GeneratedValue
    id: long | null = null;

    userEnabled: boolean = true; // <2>

    constructor(public userName: string) {
    }
}
