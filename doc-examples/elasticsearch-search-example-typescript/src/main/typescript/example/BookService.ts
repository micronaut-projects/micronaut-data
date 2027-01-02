import { SearchQuery } from "java:io.micronaut.data.model.search";
import { Singleton } from "java:jakarta.inject";
import { BookRepository } from "./BookRepository";

@Singleton
export class BookService {
    constructor(private readonly bookRepository: BookRepository) {
    }

    async titlesMatching(query: string): Promise<string[]> {
        const titles: string[] = [];
        // tag::search[]
        const results = await this.bookRepository.search(query); // <1>
        for (const hit of results) {
            const book = hit.entity(); // <2>
            const score = hit.score().value(); // <3>
            // end::search[]
            titles.push(book.title);
            // tag::search[]
        }
        const hits = await this.bookRepository.countHits(query); // <4>
        // end::search[]
        return titles;
    }

    async titlesLike(query: string): Promise<string[]> {
        // tag::options[]
        const boosted = SearchQuery.builder(query)
            .boost("title", 5) // <1>
            .fuzzy(2) // <2>
            .build();
        const results = await this.bookRepository.search(boosted);
        // end::options[]
        return [...results].map(hit => hit.entity().title);
    }
}
