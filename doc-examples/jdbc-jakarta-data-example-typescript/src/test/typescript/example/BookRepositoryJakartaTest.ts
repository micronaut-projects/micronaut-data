import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Sort } from "java:jakarta.data";
import { PageRequest } from "java:jakarta.data.page";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

@MicronautTest({ transactional: false })
export class BookRepositoryJakartaTest {
    @Inject bookRepository!: BookRepository;

    @BeforeEach
    async setup(): Promise<void> {
        await this.bookRepository.saveAll([
            new Book("The Stand", 1000),
            new Book("The Shining", 600),
            new Book("The Power of the Dog", 500),
            new Book("The Border", 700),
            new Book("Along Came a Spider", 300),
            new Book("Pet Cemetery", 400),
            new Book("A Game of Thrones", 900),
            new Book("A Clash of Kings", 1100)
        ]);
    }

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
    }

    @Test
    async testPageable(): Promise<void> {
        // tag::pageable[]
        const slice = await this.bookRepository.list(PageRequest.ofSize(3));
        const resultList = await this.bookRepository.findByPagesGreaterThan(500, PageRequest.ofSize(3));
        const page = await this.bookRepository.findByTitleLike("The%", PageRequest.ofSize(3));
        // end::pageable[]

        Assertions.assertEquals(3, slice.numberOfElements());
        Assertions.assertEquals(3, resultList.length);
        Assertions.assertEquals(3, page.numberOfElements());
        Assertions.assertEquals(2, page.totalPages());
    }

    @Test
    async testCursoredPageable(): Promise<void> {
        // tag::cursored-pageable[]
        const order = Sort.asc<Book>("title");
        const page = // <1>
            await this.bookRepository.find(PageRequest.ofSize(5), order);
        const page2 = await this.bookRepository.find(page.nextPageRequest(), order); // <2>
        const pageByPagesBetween = // <3>
            await this.bookRepository.findByPagesBetween(400, 700, PageRequest.ofSize(3));
        const pageByTitleStarts = // <4>
            await this.bookRepository.findByTitleStartingWith("The", PageRequest.ofSize(3));
        // end::cursored-pageable[]

        Assertions.assertEquals(5, page.numberOfElements());
        Assertions.assertEquals(3, page2.numberOfElements());
        Assertions.assertEquals(3, pageByPagesBetween.numberOfElements());
        Assertions.assertEquals(3, pageByTitleStarts.numberOfElements());
    }
}
