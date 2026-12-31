import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { ArchivedMovieRepository } from "./ArchivedMovieRepository";
import { Movie } from "./Movie";
import { MovieRepository } from "./MovieRepository";

// Each driver connects to a server of its own
@MicronautTest({ transactional: false })
@Property({ name: "micronaut.data.neo4j.drivers.archive.uri", value: "${test.archive.uri}" })
export class ArchivedMovieRepositorySpec {
    @Inject archivedMovieRepository!: ArchivedMovieRepository;

    @Inject movieRepository!: MovieRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.archivedMovieRepository.deleteAll();
    }

    @Test
    async testArchiveDriver(): Promise<void> {
        await this.archivedMovieRepository.save(new Movie("Metropolis", "The mediator between head and hands must be the heart", 1927));

        Assertions.assertTrue(await this.archivedMovieRepository.existsById("Metropolis"));
        Assertions.assertFalse(await this.movieRepository.existsById("Metropolis"));
    }
}
