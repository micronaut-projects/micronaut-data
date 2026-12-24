import { Controller, Get } from "java:io.micronaut.http.annotation";
import { Flux, Mono } from "java:reactor.core.publisher";
import type { long } from "micronaut";
import { Author } from "./Author";
import { AuthorRepository } from "./AuthorRepository";

@Controller("/authors")
export class AuthorController {
    constructor(private readonly repository: AuthorRepository) {
    }

    @Get
    all(): Flux<Author> { // <1>
        return this.repository.findAll();
    }

    @Get("/{id}")
    get(id: long): Mono<Author> { // <2>
        return this.repository.findById(id);
    }
}
