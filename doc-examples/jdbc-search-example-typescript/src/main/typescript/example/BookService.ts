import { Pageable } from "java:io.micronaut.data.model";
import { MatchMode, SearchQuery } from "java:io.micronaut.data.model.search";
import { Vector } from "java:io.micronaut.data.model.vector";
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

    async titlesContainingEveryWord(query: string): Promise<string[]> {
        // tag::searchQuery[]
        const searchQuery = SearchQuery.builder(query) // <1>
            .fields("title") // <2>
            .mode(MatchMode.ALL) // <3>
            .build();
        const results = await this.bookRepository.search(searchQuery); // <4>
        const firstPage = await this.bookRepository.search(searchQuery, Pageable.from(0, 10)); // <5>
        // end::searchQuery[]
        return [...results].map(hit => hit.entity().title);
    }

    async hybridTitles(query: string, embedding: Vector): Promise<string[]> {
        // tag::hybrid[]
        const searchQuery = SearchQuery.builder(query)
            .vector("embedding", embedding) // <1>
            .textWeight(1.0).vectorWeight(1.0).candidates(50) // <2>
            .build();
        const results = await this.bookRepository.search(searchQuery);
        for (const hit of results) {
            const fusedScore = hit.score().value(); // <3>
        }
        // end::hybrid[]
        return [...results].map(hit => hit.entity().title);
    }

    async highlightedTitles(query: string): Promise<string[]> {
        // tag::highlight[]
        const searchQuery = SearchQuery.builder(query)
            .highlight("title") // <1>
            .build();
        const fragments: string[] = [];
        for (const hit of await this.bookRepository.search(searchQuery)) {
            fragments.push(...hit.highlights().get("title")!); // <2>
        }
        // end::highlight[]
        return fragments;
    }
}
