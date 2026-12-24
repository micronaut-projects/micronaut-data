import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { AbstractBookRepository } from "./AbstractBookRepository";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

@MicronautTest({ transactional: false })
export class BookRepositorySpec {
    // tag::inject[]
    @Inject bookRepository!: BookRepository;
    // end::inject[]

    @Inject abstractBookRepository!: AbstractBookRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
    }

    @Test
    async testCrud(): Promise<void> {
        // Create: Save a new book
        // tag::save[]
        const saved = await this.bookRepository.save(new Book("The Stand", 1000));
        // end::save[]
        const id = saved.id!;
        Assertions.assertNotNull(id);

        // Read: Read a book from the database
        // tag::read[]
        const book = (await this.bookRepository.findById(id)).orElse(null);
        // end::read[]
        Assertions.assertEquals("The Stand", book!.title);
        Assertions.assertEquals(1000, book!.pages);
        Assertions.assertEquals(1, await this.bookRepository.count());
        Assertions.assertEquals(1000, (await this.bookRepository.find("The Stand"))!.pages);
        Assertions.assertEquals(1, (await this.abstractBookRepository.findByTitle("The Stand")).length);

        // Update: Update the book
        // tag::update[]
        await this.bookRepository.updateTitle(id, "Changed");
        // end::update[]
        await this.bookRepository.updatePages(id, 900);
        const changed = (await this.bookRepository.findById(id)).orElseThrow();
        Assertions.assertEquals("Changed", changed.title);
        Assertions.assertEquals(900, changed.pages);

        // Delete: Delete the book
        // tag::delete[]
        await this.bookRepository.deleteById(id);
        // end::delete[]
        Assertions.assertEquals(0, await this.bookRepository.count());
    }

    @Test
    async testCustomQueries(): Promise<void> {
        const { bookRepository } = this;
        await bookRepository.saveAll([new Book("The Stand", 1000), new Book("The Shining", 600), new Book("Carrie", 200)]);

        Assertions.assertEquals("The Shining,The Stand", titles(await bookRepository.customFind("^The")));
        Assertions.assertEquals("The Shining,The Stand", titles(await bookRepository.customAggregate("^The")));

        await bookRepository.customUpdate("^The");
        Assertions.assertEquals("100,100", (await bookRepository.customFind("^The")).map(book => book.pages).join());
        Assertions.assertEquals(200, (await bookRepository.find("Carrie"))!.pages);

        await bookRepository.customDelete("^The");
        Assertions.assertEquals("Carrie", titles(await bookRepository.customFind(".*")));
    }
}

function titles(books: Book[]): string {
    return books.map(book => book.title).join();
}
