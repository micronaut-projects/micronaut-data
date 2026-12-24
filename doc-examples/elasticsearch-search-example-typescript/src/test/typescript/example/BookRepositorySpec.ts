import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";
import { BookService } from "./BookService";
import { ReactiveBookRepository } from "./ReactiveBookRepository";

@MicronautTest({ transactional: false })
export class BookRepositorySpec {
    @Inject bookRepository!: BookRepository;

    @Inject bookService!: BookService;

    @Inject reactiveBookRepository!: ReactiveBookRepository;

    @BeforeEach
    async setup(): Promise<void> {
        await this.bookRepository.deleteAll();
        await this.bookRepository.saveAll([
            new Book("Cooking with Coffee", "Recipes and desserts made with coffee beans", "Bean"),
            new Book("Baking Bread", "Sourdough and yeast breads for the home baker", "Dough"),
            new Book("The Coffee Roaster", "Roasting coffee at home, from green beans to espresso", "Roast")
        ]);
    }

    @Test
    async searchOrdersByRelevance(): Promise<void> {
        const results = await this.bookRepository.search("coffee");
        Assertions.assertEquals(2, results.totalHits());
        const scores = [...results].map(hit => hit.score().value());
        Assertions.assertTrue(scores[0] >= scores[1]);
        Assertions.assertEquals(2, await this.bookRepository.countHits("coffee"));
        Assertions.assertEquals("Baking Bread", (await this.bookService.titlesMatching("bread OR sourdough")).join());
        Assertions.assertEquals(1, (await this.bookRepository.search("coffee -desserts")).totalHits());
    }

    @Test
    async derivedSearchFinders(): Promise<void> {
        const { bookRepository } = this;
        Assertions.assertEquals(1, (await bookRepository.findByTitleSearch("roaster")).length);
        const [first] = await bookRepository.searchByTitleSearchAll("coffee roaster");
        Assertions.assertEquals("The Coffee Roaster", first.entity().title);
        Assertions.assertEquals(1, (await bookRepository.findByDescriptionSearchPhrase("coffee beans")).length);
        Assertions.assertEquals(0, (await bookRepository.findByDescriptionSearchPhrase("beans coffee")).length);
        Assertions.assertEquals(2, (await bookRepository.findByTitleSearchPrefix("coff")).length);
        Assertions.assertEquals(1, (await bookRepository.findBySearchAndAuthor("coffee", "Bean")).length);
    }

    @Test
    async searchOptions(): Promise<void> {
        const titles = await this.bookService.titlesLike("cofee");
        Assertions.assertEquals("Cooking with Coffee,The Coffee Roaster", titles.sort().join());
    }

    @Test
    async nativeQuery(): Promise<void> {
        const results = await this.bookRepository.titleMatchesBy("coffee", "Roast");
        Assertions.assertEquals("The Coffee Roaster", [...results].map(hit => hit.entity().title).join());
    }

    @Test
    async reactiveSearch(): Promise<void> {
        const { reactiveBookRepository } = this;
        const results = (await reactiveBookRepository.searchBySearch("coffee"))!;
        Assertions.assertEquals(2, results.totalHits());
        const books = [...results].map(hit => hit.entity());
        Assertions.assertTrue(books.every(book => book instanceof Book));
        Assertions.assertEquals("Cooking with Coffee,The Coffee Roaster", books.map(book => book.title).sort().join());
        const titles: string[] = [];
        for await (const book of reactiveBookRepository.findByTitleSearch("roaster")) {
            titles.push(book.title);
        }
        Assertions.assertEquals("The Coffee Roaster", titles.join());
        Assertions.assertEquals(3, await reactiveBookRepository.count());
        Assertions.assertEquals(2, (await reactiveBookRepository.search("coffee"))!.totalHits());
        Assertions.assertEquals(2, await reactiveBookRepository.countHits("coffee"));
    }
}
