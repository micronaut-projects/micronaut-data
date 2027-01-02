import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import type { int, long } from "micronaut";

@MappedEntity
export class User {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        public firstName: string,
        public lastName: string,
        public email: string,
        public age: int,
        public status: string,
        public department: string
    ) {
    }
}
