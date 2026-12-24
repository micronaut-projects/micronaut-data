import { SearchQuery } from "java:io.micronaut.data.model.search";
import { FloatVector } from "java:io.micronaut.data.model.vector";
import { Score } from "java:io.micronaut.data.model.vector.search";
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
            new Book("Cooking with Coffee", "Recipes and desserts made with coffee beans", "Bean", new FloatVector([1, 0, 0])),
            new Book("Baking Bread", "Sourdough and yeast breads for the home baker", "Dough", new FloatVector([0.2, 0.9, 0])),
            new Book("The Coffee Roaster", "Roasting coffee at home, from green beans to espresso", "Roast", new FloatVector([0.9, 0.1, 0]))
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
        const repository = this.bookRepository;
        Assertions.assertEquals(1, (await repository.findByTitleSearch("roaster")).length);
        const [first] = await repository.searchByTitleSearchAll("coffee roaster");
        Assertions.assertEquals("The Coffee Roaster", first.entity().title);
        Assertions.assertEquals(1, (await repository.findByDescriptionSearchPhrase("coffee beans")).length);
        Assertions.assertEquals(0, (await repository.findByDescriptionSearchPhrase("beans coffee")).length);
        Assertions.assertEquals(2, (await repository.findByTitleSearchPrefix("coff")).length);
        Assertions.assertEquals(1, (await repository.findBySearchAndAuthor("coffee", "Bean")).length);
        Assertions.assertEquals(2, (await repository.searchByTitleSearch("coffee", new Score(0))).totalHits());
        Assertions.assertEquals(0, (await repository.searchByTitleSearch("coffee", new Score(100))).totalHits());
    }

    @Test
    async programmaticSearchQuery(): Promise<void> {
        Assertions.assertEquals("The Coffee Roaster", (await this.bookService.titlesContainingEveryWord("coffee roaster")).join());
        Assertions.assertEquals("", (await this.bookService.titlesContainingEveryWord("coffee beans")).join());
        Assertions.assertEquals(2, (await this.bookRepository.search(SearchQuery.of("coffee"))).totalHits());
    }

    @Test
    async hybridSearch(): Promise<void> {
        // the bread book is the only text hit and third by vector similarity, so it collects both ranks
        Assertions.assertEquals("Baking Bread,Cooking with Coffee,The Coffee Roaster",
            (await this.bookService.hybridTitles("bread", new FloatVector([1, 0, 0]))).join());
    }

    @Test
    async highlighting(): Promise<void> {
        const fragments = await this.bookService.highlightedTitles("coffee");
        Assertions.assertEquals(2, fragments.length);
        Assertions.assertTrue(fragments.every(fragment => fragment.includes("<em>Coffee</em>")));
    }
}
