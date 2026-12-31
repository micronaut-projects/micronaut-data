import { OptimisticLockException } from "java:io.micronaut.data.exceptions";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Article } from "./Article";
import { ArticleRepository } from "./ArticleRepository";

@MicronautTest({ transactional: false })
export class ArticleRepositorySpec {
    @Inject articleRepository!: ArticleRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.articleRepository.deleteAll();
    }

    @Test
    async testOptimisticLocking(): Promise<void> {
        const { articleRepository } = this;
        // tag::optimisticLocking[]
        await articleRepository.save(new Article("graphs", "Graphs", "Ada")); // <1>
        const first = (await articleRepository.findById("graphs")).orElseThrow();
        const second = (await articleRepository.findById("graphs")).orElseThrow();

        first.title = "Graph databases";
        await articleRepository.update(first); // <2>

        second.title = "Graphs everywhere";
        let conflict = false;
        try {
            await articleRepository.update(second); // <3>
        } catch (e) {
            conflict = e instanceof OptimisticLockException;
        }
        // end::optimisticLocking[]

        Assertions.assertTrue(conflict);
        const stored = (await articleRepository.findById("graphs")).orElseThrow();
        Assertions.assertEquals("Graph databases", stored.title);
        Assertions.assertEquals(1, stored.version);
        Assertions.assertEquals("graphs", (await articleRepository.findByAuthor("Ada")).map(article => article.slug).join());
    }
}
