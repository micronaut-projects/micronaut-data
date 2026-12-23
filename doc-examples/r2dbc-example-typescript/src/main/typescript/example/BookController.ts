import { Controller, Get } from "java:io.micronaut.http.annotation";
import { Flux } from "java:reactor.core.publisher";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

@Controller("/books")
export class BookController {
    constructor(private readonly bookRepository: BookRepository) {
    }

    @Get
    all(): Flux<Book> {
        return this.bookRepository.findAll();
    }
}
