import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { R2dbcRepository } from "java:io.micronaut.data.r2dbc.annotation";
import { ReactiveStreamsCrudRepository } from "java:io.micronaut.data.repository.reactive";
import { Flux, Mono } from "java:reactor.core.publisher";
import type { long } from "micronaut";
import { Author } from "./Author";

export interface AuthorRepository extends ReactiveStreamsCrudRepository<Author, long> {
}

@R2dbcRepository({ dialect: Dialect.POSTGRES }) // <1>
export abstract class AuthorRepository {
    abstract findById(id: long): Mono<Author>; // <2>

    abstract findAll(): Flux<Author>;
}
