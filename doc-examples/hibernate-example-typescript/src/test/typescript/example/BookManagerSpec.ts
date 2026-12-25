import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { BookManager } from "./BookManager";
import { BookRepository } from "./BookRepository";

@MicronautTest({ transactional: false })
export class BookManagerSpec {
    @Inject bookManager!: BookManager;

    @Inject bookRepository!: BookRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
    }

    @Test
    async testTheBookIsSaved(): Promise<void> {
        await this.bookManager.saveBook("The Stand", 1000);
        Assertions.assertEquals(1000, (await this.bookRepository.findByTitle("The Stand"))!.pages);
    }
}
