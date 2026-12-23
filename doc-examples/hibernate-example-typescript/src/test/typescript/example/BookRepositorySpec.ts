import { Pageable } from "java:io.micronaut.data.model";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { AbstractBookRepository } from "./AbstractBookRepository";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

@MicronautTest
export class BookRepositorySpec {
    @Inject bookRepository!: BookRepository;

    @Inject abstractBookRepository!: AbstractBookRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bookRepository.deleteAll();
    }

    @Test
    async testCrud(): Promise<void> {
        const { id } = await this.bookRepository.save(new Book("The Stand", 1000));
        Assertions.assertNotNull(id);

        let book = (await this.bookRepository.findById(id!)).orElseThrow();
        Assertions.assertEquals("The Stand", book.title);

        book.title = "Changed";
        await this.bookRepository.update(book);
        await this.bookRepository.updatePages(id!, 1200);
        book = (await this.bookRepository.findById(id!)).orElseThrow();
        Assertions.assertEquals("Changed", book.title);
        Assertions.assertEquals(1200, book.pages);

        await this.bookRepository.updateByTitle("Changed", 1300);
        Assertions.assertEquals(1300, (await this.bookRepository.find("Changed"))!.pages);

        // tag::delete[]
        await this.bookRepository.deleteById(id!);
        // end::delete[]
        Assertions.assertEquals(0, await this.bookRepository.count());
    }

    @Test
    async testPageable(): Promise<void> {
        await this.saveBooks();

        // tag::pageable[]
        const slice = await this.bookRepository.list(Pageable.from(0, 3));
        const resultList = await this.bookRepository.findAllByPagesGreaterThan(500, Pageable.from(0, 3));
        const page = await this.bookRepository.findByTitleLike("The%", Pageable.from(0, 3));
        // end::pageable[]

        Assertions.assertEquals(3, slice.getNumberOfElements());
        Assertions.assertEquals(3, resultList.length);
        Assertions.assertEquals(3, page.getNumberOfElements());
        Assertions.assertEquals(4, page.getTotalSize());

        Assertions.assertEquals(1, this.abstractBookRepository.findByTitle("The Shining").length);
    }

    @Test
    async testFinders(): Promise<void> {
        await this.saveBooks();

        Assertions.assertEquals(600, (await this.bookRepository.findByTitle("The Shining"))!.pages);
        Assertions.assertEquals(600, (await this.bookRepository.getByTitle("The Shining"))!.pages);
        Assertions.assertEquals(600, (await this.bookRepository.retrieveByTitle("The Shining"))!.pages);
        Assertions.assertEquals(5, (await this.bookRepository.findByPagesGreaterThan(500)).length);
        Assertions.assertEquals(3, (await this.bookRepository.findByPagesGreaterThanOrTitleLike(950, "%Shining")).length);
        Assertions.assertEquals("A Clash of Kings,The Stand",
            (await this.bookRepository.findTitleByPagesGreaterThan(950)).sort().join());
        Assertions.assertEquals(3, (await this.bookRepository.findTop3ByTitleLike("The%")).length);
        Assertions.assertEquals("A Clash of Kings", (await this.bookRepository.listOrderByTitle())[0].title);
        Assertions.assertEquals("The Stand", (await this.bookRepository.listOrderByTitleDesc())[0].title);
        Assertions.assertEquals(1, (await this.bookRepository.listBooks("The Border")).length);
        Assertions.assertEquals("The Shining", (await this.bookRepository.findOne("The Shining"))!.title);
    }

    @Test
    async testCustomQueries(): Promise<void> {
        await this.bookRepository.insertCustomExp(new Book("The Stand", 1000));
        Assertions.assertNotNull(await this.bookRepository.find("The StandABC")); // Modified by expression

        await this.bookRepository.insertOne(new Book("One", 1));
        await this.bookRepository.insertMany([new Book("Two", 2), new Book("Three", 3)]);
        await this.bookRepository.persist("Four", 4);
        Assertions.assertEquals(5, await this.bookRepository.count());

        const one = (await this.bookRepository.find("One"))!;
        one.title = "Changed 1";
        await this.bookRepository.updateOne(one);
        const two = (await this.bookRepository.find("Two"))!;
        two.title = "Changed 2";
        await this.bookRepository.updateMany([two]);
        Assertions.assertEquals(1, (await this.bookRepository.find("Changed 1"))!.pages);
        Assertions.assertEquals(2, (await this.bookRepository.find("Changed 2"))!.pages);

        await this.bookRepository.deleteOne(one);
        await this.bookRepository.deleteMany([two]);
        await this.bookRepository.remove("Three");
        await this.bookRepository.deleteByTitleLike("The Stand%");
        Assertions.assertEquals("Four", (await this.bookRepository.listOrderByTitle()).map(book => book.title).join());
    }

    private async saveBooks(): Promise<void> {
        // tag::saveall[]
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
        // end::saveall[]
    }
}
