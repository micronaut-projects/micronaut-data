import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";
import { BookService } from "./BookService";

@MicronautTest({ transactional: false })
export class BookRepositorySpec {
    @Inject bookRepository!: BookRepository;

    @Inject bookService!: BookService;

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
        Assertions.assertEquals(1, (await bookRepository.findBySearchAndAuthor("coffee", "Bean")).length);
    }
}
