import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

@MicronautTest({ transactional: false })
export class BookRepositorySpec {
    @Inject bookRepository!: BookRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
    }

    @Test
    async testCrud(): Promise<void> {
        // tag::save[]
        let book = new Book(null, null, "The Stand", 1000);
        book = await this.bookRepository.save(book);
        // end::save[]
        Assertions.assertNotNull(book.id);

        const found = (await this.bookRepository.findById(book.id!)).orElseThrow();
        Assertions.assertEquals("The Stand", found.title);
        Assertions.assertEquals(1000, found.pages);
        Assertions.assertNotNull(found.dateCreated);

        await this.bookRepository.deleteById(book.id!);
        Assertions.assertEquals(0, await this.bookRepository.count());
    }
}
