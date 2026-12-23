import { R2dbcOperations } from "java:io.micronaut.data.r2dbc.operations";
import { HttpClient } from "java:io.micronaut.http.client";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Author } from "./Author";
import { AuthorRepository } from "./AuthorRepository";
import { AuthorService } from "./AuthorService";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";
import { TransactionalLibrary } from "./TransactionalLibrary";

@MicronautTest({ transactional: false })
export class BookControllerTest {
    @Inject @Client("/") client!: HttpClient;
    @Inject operations!: R2dbcOperations;
    @Inject authorRepository!: AuthorRepository;
    @Inject bookRepository!: BookRepository;
    @Inject authorService!: AuthorService;
    @Inject library!: TransactionalLibrary;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
        await this.authorRepository.deleteAll();
    }

    @Test
    async testDeclarativeTransaction(): Promise<void> {
        Assertions.assertEquals("The Stand,The Shining,Along Came a Spider", await titles(this.authorService.setupData()));
        Assertions.assertEquals("Along Came a Spider,The Shining,The Stand", await this.listBooks());
    }

    @Test
    async testProgrammaticTransaction(): Promise<void> {
        const { operations, authorRepository, bookRepository } = this;
        // tag::programmatic-tx[]
        const books = operations.withTransaction<Book>(async function* () {
            const king = (await authorRepository.save(new Author("Stephen King")))!;
            yield* bookRepository.saveAll([
                new Book("The Stand", 1000, king),
                new Book("The Shining", 400, king)
            ]);
            const patterson = (await authorRepository.save(new Author("James Patterson")))!;
            yield* bookRepository.save(new Book("Along Came a Spider", 300, patterson));
        });
        for await (const book of books) {
            console.log(`Saved ${book.title}`);
        }
        // end::programmatic-tx[]
        Assertions.assertEquals("Along Came a Spider,The Shining,The Stand", await this.listBooks());
    }

    @Test
    async testTransactionStatus(): Promise<void> {
        const { operations, authorRepository, bookRepository } = this;
        // tag::programmatic-tx-status[]
        const books = operations.withTransaction<Book>(async function* (status) { // <1>
            const author = (await authorRepository.save(new Author("Michael Crichton")))!;
            yield* operations.withTransaction<Book>(status, () => // <2>
                bookRepository.saveAll([
                    new Book("Jurassic Park", 300, author),
                    new Book("Disclosure", 400, author)
                ]));
        });
        for await (const book of books) {
            console.log(`Saved ${book.title}`);
        }
        // end::programmatic-tx-status[]
        Assertions.assertEquals("Disclosure,Jurassic Park", await this.listBooks());
    }

    @Test
    async testAFailureRollsBackAProgrammaticTransaction(): Promise<void> {
        const { operations, authorRepository, bookRepository } = this;
        await this.assertRolledBack(titles(operations.withTransaction<Book>(async function* () {
            const author = (await authorRepository.save(new Author("Stephen King")))!;
            await bookRepository.save(new Book("The Stand", 1000, author));
            yield* bookRepository.save(new Book("The Shining", 400, author));
            for await (const book of bookRepository.saveAll([new Book("Carrie", 200, author)])) {
                yield book;
            }
            throw new Error("roll back");
        })));
    }

    @Test
    async testAFailureRollsBackATransactionalMethod(): Promise<void> {
        await this.assertRolledBack(this.library.saveAndFail());
    }

    @Test
    async testAFailureRollsBackATransactionalStream(): Promise<void> {
        await this.assertRolledBack(titles(this.library.streamAndFail()));
    }

    @Test
    async testBooksAreNotSavedWithoutATransaction(): Promise<void> {
        const author = (await this.authorRepository.save(new Author("Stephen King")))!;
        const book = new Book("The Stand", 1000, author);
        for (const books of [this.bookRepository.save(book), this.bookRepository.saveAll([book])]) {
            let saved: string | null = null;
            try {
                saved = await titles(books);
            } catch (e) {
                Assertions.assertTrue(String(e).toLowerCase().includes("transaction"), String(e));
            }
            Assertions.assertNull(saved, "A transaction is mandatory");
        }
        Assertions.assertEquals("", await this.listBooks());
    }

    private async assertRolledBack(result: Promise<unknown>): Promise<void> {
        let failure: unknown = null;
        try {
            await result;
        } catch (e) {
            failure = e;
        }
        Assertions.assertTrue(String(failure).includes("roll back"), String(failure));
        Assertions.assertEquals("", await this.listBooks());
        Assertions.assertEquals(0, await this.authorRepository.count());
    }

    private async listBooks(): Promise<string> {
        const books: Book[] = JSON.parse((await this.client.retrieve("/books"))!);
        return books.map(book => book.title).sort().join();
    }
}

async function titles(books: AsyncIterable<Book>): Promise<string> {
    const found: string[] = [];
    for await (const book of books) {
        found.push(book.title);
    }
    return found.join();
}
