import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { AbstractBookRepository } from "./AbstractBookRepository";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";
import { ItemPrice } from "./ItemPrice";

@MicronautTest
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
        const newBook = new Book("The Stand", 1000);
        newBook.itemPrice = new ItemPrice(200);
        const saved = await this.bookRepository.save(newBook);
        // end::save[]
        const id = saved.id!;
        Assertions.assertNotNull(id);
        Assertions.assertNotNull(saved.createdDate);
        Assertions.assertNotNull(saved.updatedDate);

        // Read: Read a book from the database
        // tag::read[]
        const book = (await this.bookRepository.findById(id)).orElse(null);
        // end::read[]
        Assertions.assertEquals("The Stand", book!.title);
        Assertions.assertEquals(200, book!.itemPrice!.price);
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
}
