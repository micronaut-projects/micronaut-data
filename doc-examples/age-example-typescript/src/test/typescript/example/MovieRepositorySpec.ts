import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Movie } from "./Movie";
import { MovieRepository } from "./MovieRepository";
import { Person } from "./Person";

@MicronautTest({ transactional: false })
export class MovieRepositorySpec {
    @Inject movieRepository!: MovieRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.movieRepository.deleteAll();
    }

    @Test
    async testSaveAndFind(): Promise<void> {
        const { movieRepository } = this;
        // tag::save[]
        const lana = new Person("Lana Wachowski", 1965);
        await movieRepository.save(new Movie("The Matrix", 1999, [lana])); // <1>
        await movieRepository.save(new Movie("The Matrix Reloaded", 2003, [lana]));

        const directedByLana = await movieRepository.findByDirectorsName("Lana Wachowski"); // <2>
        // end::save[]

        Assertions.assertEquals(2, directedByLana.length);
        const recent = await movieRepository.findByReleasedGreaterThanOrderByReleased(2000);
        Assertions.assertEquals("The Matrix Reloaded", recent.map(movie => movie.title).join());
    }
}
