import { Singleton } from "java:jakarta.inject";
import { Transactional } from "java:jakarta.transaction";
import { Author } from "./Author";
import { AuthorRepository } from "./AuthorRepository";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

@Singleton
export class AuthorService {
    constructor( // <1>
        private readonly authorRepository: AuthorRepository,
        private readonly bookRepository: BookRepository
    ) {
    }

    @Transactional // <2>
    async *setupData(): AsyncIterable<Book> {
        const king = (await this.authorRepository.save(new Author("Stephen King")))!;
        yield* this.bookRepository.saveAll([
            new Book("The Stand", 1000, king),
            new Book("The Shining", 400, king)
        ]);
        const patterson = (await this.authorRepository.save(new Author("James Patterson")))!;
        yield* this.bookRepository.save(new Book("Along Came a Spider", 300, patterson));
    }
}
