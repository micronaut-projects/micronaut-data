import { BeanContext } from "java:io.micronaut.context";
import { Query } from "java:io.micronaut.data.annotation";
import { CursoredPageable, Pageable, Sort } from "java:io.micronaut.data.model";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { String as JavaString } from "java:java.lang";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { AbstractBookRepository } from "./AbstractBookRepository";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";
import { Review } from "./Review";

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

    // tag::metadata[]
    @Inject beanContext!: BeanContext;

    @Test
    testAnnotationMetadata(): void {
        const query = this.beanContext.getBeanDefinition(BookRepository) // <1>
            .getRequiredMethod("find", JavaString) // <2>
            .getAnnotationMetadata()
            .stringValue(Query) // <3>
            .orElse(null);
        Assertions.assertEquals( // <4>
            "SELECT book_.`id`,book_.`title`,book_.`pages` FROM `book` book_ WHERE (book_.`title` = ?)",
            query
        );
    }
    // end::metadata[]

    @Test
    async testCrud(): Promise<void> {
        // Create: Save a new book
        // tag::save[]
        let book: Book | null = new Book("The Stand", 1000);
        book = await this.bookRepository.save(book);
        // end::save[]
        const id = book.id!;
        Assertions.assertNotNull(id);

        // Read: Read a book from the database
        // tag::read[]
        book = (await this.bookRepository.findById(id)).orElse(null);
        // end::read[]
        Assertions.assertEquals("The Stand", book!.title);

        // Check the count
        Assertions.assertEquals(1, await this.bookRepository.count());
        Assertions.assertEquals(1, [...await this.bookRepository.findAll()].length);

        // Update: Update the book and save it again
        // tag::update[]
        await this.bookRepository.updateTitle(id, "Changed");
        // end::update[]
        await this.bookRepository.updatePages(id, 900);
        book = (await this.bookRepository.findById(id)).orElse(null);
        Assertions.assertEquals("Changed", book!.title);
        Assertions.assertEquals(900, book!.pages);

        // Delete: Delete the book
        // tag::delete[]
        await this.bookRepository.deleteById(id);
        // end::delete[]
        Assertions.assertEquals(0, await this.bookRepository.count());
    }

    @Test
    async testPageable(): Promise<void> {
        await this.saveBooks();

        const slice = await this.bookRepository.list(Pageable.from(0, 3));
        const resultList = await this.bookRepository.findByPagesGreaterThan(500, Pageable.from(0, 3));
        const page = await this.bookRepository.findByTitleLike("The%", Pageable.from(0, 3));

        Assertions.assertEquals(3, slice.getNumberOfElements());
        Assertions.assertEquals(3, resultList.length);
        Assertions.assertEquals(3, page.getNumberOfElements());
        Assertions.assertEquals(4, page.getTotalSize());

        const results = this.abstractBookRepository.findByTitle("The Shining");
        Assertions.assertEquals(1, results.length);
        Assertions.assertEquals(600, results[0].pages);
    }

    @Test
    async testCursoredPageable(): Promise<void> {
        await this.saveBooks();

        // tag::cursored-pageable[]
        const page = // <1>
            await this.bookRepository.query(CursoredPageable.from(5, Sort.of(Sort.Order.asc("title"))));
        const page2 = await this.bookRepository.query(page.nextPageable()); // <2>
        const pageByPagesBetween = // <3>
            await this.bookRepository.findByPagesBetween(400, 700, Pageable.from(0, 3));
        const pageByTitleStarts = // <4>
            await this.bookRepository.findByTitleStartingWith("The", CursoredPageable.from(3, Sort.unsorted()));
        // end::cursored-pageable[]

        Assertions.assertEquals(5, page.getNumberOfElements());
        Assertions.assertEquals(3, page2.getNumberOfElements());
        Assertions.assertEquals(3, pageByPagesBetween.getNumberOfElements());
        Assertions.assertEquals(3, pageByTitleStarts.getNumberOfElements());
    }

    @Test
    async testDto(): Promise<void> {
        await this.bookRepository.save(new Book("The Shining", 400));
        const book = await this.bookRepository.findOne("The Shining");
        Assertions.assertEquals("The Shining", book!.title);
    }

    @Test
    async testExpressions(): Promise<void> {
        await this.bookRepository.insertCustomExp(new Book("The Stand", 1000));

        const book = await this.bookRepository.find("The StandABC"); // Modified by expression
        Assertions.assertEquals(1000, book!.pages);
        Assertions.assertEquals(1, await this.bookRepository.count());
    }

    @Test
    async testNativeQuery(): Promise<void> {
        await this.saveBooks();
        const books = await this.bookRepository.findBooks("The S%");
        Assertions.assertEquals("The Shining,The Stand", books.map(book => book.title).sort().join());
    }

    @Test
    async testOneToManyCustomQuery(): Promise<void> {
        await this.bookRepository.save(new Book("Dummy Book", 20, [
            new Review("Anonymous", "Lorem Ipsum"),
            new Review("Member", "Interesting")
        ]));
        const books = await this.bookRepository.searchBooksByTitle("Dummy Book");
        Assertions.assertEquals(1, books.length);
        Assertions.assertEquals("Dummy Book", books[0].title);
        Assertions.assertEquals(2, books[0].reviews.length);
    }

    private async saveBooks(): Promise<void> {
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
}
