import { Neo4jReactorRepositoryOperations } from "java:io.micronaut.data.neo4j.operations";
import { Neo4jReactorTransactionOperations } from "java:io.micronaut.data.neo4j.transaction";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { TransactionDefinition } from "java:io.micronaut.transaction";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Movie } from "./Movie";
import { ReactiveMovieRepository } from "./ReactiveMovieRepository";

@MicronautTest({ transactional: false })
export class ReactiveMovieRepositorySpec {
    @Inject movieRepository!: ReactiveMovieRepository;

    @Inject transactionOperations!: Neo4jReactorTransactionOperations;

    @Inject reactiveOperations!: Neo4jReactorRepositoryOperations;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.movieRepository.deleteAll();
    }

    @Test
    async testReactive(): Promise<void> {
        const { movieRepository } = this;
        // tag::reactive[]
        const saved = movieRepository.saveAll([ // <1>
            new Movie("The Matrix", "Welcome to the Real World", 1999),
            new Movie("Speed", "Get ready for rush hour", 1994)
        ]);
        for await (const movie of saved) {
            console.log(`Saved ${movie.title}`);
        }

        const titles: string[] = [];
        for await (const movie of movieRepository.findByReleasedGreaterThan(1995)) { // <2>
            titles.push(movie.title);
        }
        // end::reactive[]

        Assertions.assertEquals("The Matrix", titles.join());
    }

    @Test
    async testTransactions(): Promise<void> {
        const { movieRepository, transactionOperations } = this;

        // tag::transactionOperations[]
        const saved = transactionOperations.withTransaction<Movie>(TransactionDefinition.DEFAULT, () => // <1>
            movieRepository.saveAll([new Movie("Speed", "Get ready for rush hour", 1994)]));
        for await (const movie of saved) {
            console.log(`Saved ${movie.title}`);
        }
        // end::transactionOperations[]

        Assertions.assertEquals(1, await movieRepository.count());
    }

    @Test
    async testAFailureRollsBack(): Promise<void> {
        const { movieRepository, transactionOperations } = this;
        await assertFails(async () => {
            const saved = transactionOperations.withTransaction<Movie>(TransactionDefinition.DEFAULT, async function* () {
                yield* movieRepository.saveAll([new Movie("Speed", "Get ready for rush hour", 1994)]);
                throw new Error(`roll back ${await movieRepository.count()}`);
            });
            for await (const movie of saved) {
                console.log(`Saved ${movie.title}`);
            }
        });
        Assertions.assertEquals(0, await movieRepository.count());
    }

    @Test
    async testReactiveQuery(): Promise<void> {
        const { movieRepository, reactiveOperations } = this;
        await movieRepository.save(new Movie("Speed", "Get ready for rush hour", 1994));

        const titles: string[] = [];
        // tag::reactiveQuery[]
        for await (const movie of reactiveOperations.executeQuery("MATCH (m:Movie) RETURN m", {}, Movie)) { // <1>
            console.log(movie.title);
            // end::reactiveQuery[]
            titles.push(movie.title);
            // tag::reactiveQuery[]
        }
        // end::reactiveQuery[]

        Assertions.assertEquals("Speed", titles.join());
    }
}

async function assertFails(action: () => Promise<void>): Promise<void> {
    let failure: unknown = null;
    try {
        await action();
    } catch (e) {
        failure = e;
    }
    Assertions.assertTrue(String(failure).includes("roll back 1"), String(failure));
}
