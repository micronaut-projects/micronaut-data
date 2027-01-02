import { Argument } from "java:io.micronaut.core.type";
import { Page } from "java:io.micronaut.data.model";
import { HttpRequest } from "java:io.micronaut.http";
import { HttpClient } from "java:io.micronaut.http.client";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookSummary } from "./BookSummary";
import { PagedBookRepository } from "./PagedBookRepository";

@MicronautTest({ transactional: false })
export class BookControllerTest {
    @Inject
    @Client("/")
    private client!: HttpClient;

    @Inject
    private bookRepository!: PagedBookRepository;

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
    async testPageableBinding(): Promise<void> {
        // tag::request[]
        const page: Page<BookSummary> = (await this.client.retrieve(
            HttpRequest.GET("/books?page=1&size=3&sort=pages,desc&sort=title"), // <1>
            Argument.of(Page, BookSummary) // <2>
        ))!;
        // end::request[]

        Assertions.assertEquals(8, page.getTotalSize());
        Assertions.assertEquals(3, page.getTotalPages());
        Assertions.assertEquals(1, page.getPageNumber());
        Assertions.assertEquals(3, page.getSize());
        const orderBy = [...page.getPageable().getOrderBy()].map(order => `${order.getProperty()} ${order.getDirection()}`);
        Assertions.assertEquals("pages DESC,title ASC", orderBy.join());
        const titles = [...page.getContent()].map(book => book.title);
        Assertions.assertEquals("The Border,The Shining,The Power of the Dog", titles.join());
    }

    @Test
    async testDefaults(): Promise<void> {
        let page: Page<BookSummary> = (await this.client.retrieve(
            HttpRequest.GET("/books"), Argument.of(Page, BookSummary)))!;
        // no parameters: the first page, the default page size (the max page size: 100) and no sorting
        Assertions.assertEquals(0, page.getPageNumber());
        Assertions.assertEquals(100, page.getSize());
        Assertions.assertEquals(8, [...page.getContent()].length);
        Assertions.assertEquals(0, [...page.getPageable().getOrderBy()].length);

        page = (await this.client.retrieve(
            HttpRequest.GET("/books?size=1000&sort=title"), Argument.of(Page, BookSummary)))!;
        // the requested size is capped by the max page size
        Assertions.assertEquals(100, page.getSize());
        Assertions.assertEquals("A Clash of Kings", [...page.getContent()][0].title);
    }
}
