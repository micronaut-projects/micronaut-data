import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { PrePersist } from "java:io.micronaut.data.annotation.event";
import { NotBlank } from "java:jakarta.validation.constraints";
import { Base64 } from "java:java.util";
import type { long } from "micronaut";

@MappedEntity
export class Account {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        @NotBlank public username: string,
        public password: string
    ) {
    }

    @PrePersist
    encodePassword(): void {
        this.password = Base64.getEncoder().encodeToString(new TextEncoder().encode(this.password));
    }
}
