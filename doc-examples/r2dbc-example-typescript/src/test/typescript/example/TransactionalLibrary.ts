import { Singleton } from "java:jakarta.inject";
import { Transactional } from "java:jakarta.transaction";
import { Author } from "./Author";
import { AuthorRepository } from "./AuthorRepository";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

/** Fails after books are saved, so that nothing may be left of them. */
@Singleton
export class TransactionalLibrary {
    constructor(
        private readonly authorRepository: AuthorRepository,
        private readonly bookRepository: BookRepository
    ) {
    }

    @Transactional
    async saveAndFail(): Promise<void> {
        const author = (await this.authorRepository.save(new Author("Stephen King")))!;
        await this.bookRepository.save(new Book("The Stand", 1000, author));
        await this.bookRepository.save(new Book("The Shining", 400, author));
        throw new Error("roll back");
    }

    @Transactional
    async *streamAndFail(): AsyncIterable<Book> {
        const author = (await this.authorRepository.save(new Author("Stephen King")))!;
        yield* this.bookRepository.save(new Book("The Stand", 1000, author));
        for await (const book of this.bookRepository.saveAll([new Book("The Shining", 400, author)])) {
            yield book;
        }
        throw new Error("roll back");
    }
}
