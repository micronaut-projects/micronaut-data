import { DoubleVector } from "java:io.micronaut.data.model.vector";
import { Score, ScoringFunction } from "java:io.micronaut.data.model.vector.search";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { DocumentEmbeddingRepository } from "./DocumentEmbeddingRepository";
import { DocumentEmbeddingService } from "./DocumentEmbeddingService";

@MicronautTest({ transactional: false })
export class DocumentEmbeddingRepositorySpec {
    @Inject repository!: DocumentEmbeddingRepository;
    @Inject service!: DocumentEmbeddingService;

    @Test
    async saveAndFetchEmbedding(): Promise<void> {
        const { repository } = this;
        await repository.deleteAll();
        const vec = new DoubleVector([0.1, 0.2, 0.3]);
        const saved = await repository.store(vec);
        Assertions.assertNotNull(saved.id);

        const reloaded = (await repository.findById(saved.id!)).orElseThrow();
        Assertions.assertEquals(saved.id, reloaded.id);
        const stored = [...reloaded.embedding.toDoubleArray()];
        Assertions.assertEquals(3, stored.length);
        [0.1, 0.2, 0.3].forEach((value, i) => Assertions.assertTrue(Math.abs(stored[i] - value) < 1e-6, `${stored}`));

        await repository.store(new DoubleVector([0.15, 0.2, 0.25]));
        await repository.store(new DoubleVector([0.9, 0.1, 0.1]));
        const near = await repository.findTop2ByEmbeddingNear(vec, 2);
        Assertions.assertEquals(2, near.length);
        Assertions.assertTrue(near.some(it => it.id === saved.id));

        const scored = await repository.searchByEmbeddingNear(vec, new Score(2), ScoringFunction.COSINE);
        Assertions.assertFalse(scored.results().isEmpty());

        const approximate = [...(await repository.searchTop5ByEmbeddingNear(vec, 2)).results()];
        Assertions.assertEquals(3, approximate.length);
        Assertions.assertEquals(saved.id, approximate[0].entity().id);
    }

    @Test
    async saveOne(): Promise<void> {
        await this.repository.deleteAll();
        await this.service.saveOne();
        Assertions.assertEquals(1, await this.repository.count());
    }
}
