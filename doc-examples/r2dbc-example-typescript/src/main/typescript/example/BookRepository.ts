import { Join } from "java:io.micronaut.data.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { R2dbcRepository } from "java:io.micronaut.data.r2dbc.annotation";
import { ReactiveStreamsCrudRepository } from "java:io.micronaut.data.repository.reactive";
import { Transactional } from "java:jakarta.transaction";
import { Flux, Mono } from "java:reactor.core.publisher";
import { provided } from "micronaut";
import type { JavaIterable, long } from "micronaut";
import { Book } from "./Book";

export interface BookRepository extends ReactiveStreamsCrudRepository<Book, long> {
}

@R2dbcRepository({ dialect: Dialect.POSTGRES })
export abstract class BookRepository {
    @Join("author")
    findById(id: long): Mono<Book> {
        return provided();
    }

    @Join("author")
    findAll(): Flux<Book> {
        return provided();
    }

    // tag::mandatory[]
    @Transactional(Transactional.TxType.MANDATORY)
    save<S extends Book>(entity: S): Mono<S> {
        return provided();
    }

    @Transactional(Transactional.TxType.MANDATORY)
    saveAll<S extends Book>(entities: JavaIterable<S>): Flux<S> {
        return provided();
    }
    // end::mandatory[]
}
