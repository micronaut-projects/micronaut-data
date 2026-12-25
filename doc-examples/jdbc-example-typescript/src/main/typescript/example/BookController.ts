import { Page, Pageable } from "java:io.micronaut.data.model";
import { Controller, Get } from "java:io.micronaut.http.annotation";
import { BookSummary } from "./BookSummary";
import { PagedBookRepository } from "./PagedBookRepository";

// tag::controller[]
@Controller("/books")
export class BookController {
    constructor(private readonly bookRepository: PagedBookRepository) {
    }

    @Get // <1>
    list(pageable: Pageable): Promise<Page<BookSummary>> { // <2>
        return this.bookRepository.list(pageable); // <3>
    }
}
// end::controller[]
