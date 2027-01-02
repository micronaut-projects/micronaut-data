import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { AbstractBookRepository } from "./AbstractBookRepository";
import { Book } from "./Book";

@MicronautTest
export class BookRepositoryTest {
    @Inject bookRepository!: AbstractBookRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
    }

    @Test
    async testBooksJdbcTemplate(): Promise<void> {
        await this.bookRepository.saveAll([
            new Book(null, "The Stand", 1000),
            new Book(null, "The Shining", 600),
            new Book(null, "The Border", 700)
        ]);

        const result = this.bookRepository.findByTitle("The Shining");
        Assertions.assertEquals(1, result.length);
        Assertions.assertNotNull(result[0].id);
        Assertions.assertEquals("The Shining", result[0].title);
        Assertions.assertEquals(600, result[0].pages);
    }
}
