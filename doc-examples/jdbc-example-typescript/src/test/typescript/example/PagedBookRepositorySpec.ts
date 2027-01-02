import { Pageable, Sort } from "java:io.micronaut.data.model";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { PagedBookRepository } from "./PagedBookRepository";

@MicronautTest
export class PagedBookRepositorySpec {
    @Inject bookRepository!: PagedBookRepository;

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
    async testExplicitQueryPagination(): Promise<void> {
        // tag::explicit-usage[]
        const pageable = Pageable.from(1, 2, Sort.of(Sort.Order.desc("pages"))); // <1>
        const page = await this.bookRepository.findLongBooks(500, pageable); // <2>
        const slice = await this.bookRepository.sliceLongBooks(500, pageable); // <3>
        const list = await this.bookRepository.listLongBooks(500, Pageable.from(0, 3)); // <4>
        const sorted = await this.bookRepository.listLongBooksSorted(500, Sort.of(Sort.Order.asc("title"))); // <5>
        // end::explicit-usage[]

        Assertions.assertEquals(5, page.getTotalSize());
        Assertions.assertEquals(3, page.getTotalPages());
        Assertions.assertEquals("A Game of Thrones,The Border", titles(page.getContent()));
        Assertions.assertEquals("A Game of Thrones,The Border", titles(slice.getContent()));
        Assertions.assertEquals(3, list.length);
        Assertions.assertEquals("A Clash of Kings,A Game of Thrones,The Border,The Shining,The Stand", titles(sorted));
    }

    @Test
    async testNativeQueryPagination(): Promise<void> {
        // tag::native-usage[]
        const page = await this.bookRepository.searchByTitle("The%",
            Pageable.from(0, 3, Sort.of(Sort.Order.asc("b.pages")))); // <1>
        // end::native-usage[]

        Assertions.assertEquals(4, page.getTotalSize());
        Assertions.assertEquals(2, page.getTotalPages());
        Assertions.assertTrue(page.hasNext());
        Assertions.assertEquals("The Power of the Dog,The Shining,The Border", titles(page.getContent()));

        const last = await this.bookRepository.searchByTitle("The%", page.nextPageable());
        Assertions.assertEquals("The Stand", titles(last.getContent()));
        Assertions.assertFalse(last.hasNext());
    }
}

function titles(books: Iterable<Book>): string {
    return [...books].map(book => book.title).join();
}
