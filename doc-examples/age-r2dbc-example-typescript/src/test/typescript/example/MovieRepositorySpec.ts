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
    async testReactive(): Promise<void> {
        const { movieRepository } = this;
        // tag::reactive[]
        const lana = new Person("Lana Wachowski", 1965);
        const saved = movieRepository.saveAll([ // <1>
            new Movie("The Matrix", 1999, [lana]),
            new Movie("The Matrix Reloaded", 2003, [lana])
        ]);
        for await (const movie of saved) {
            console.log(`Saved ${movie.title}`);
        }

        const directedByLana: Movie[] = [];
        for await (const movie of movieRepository.findByDirectorsName("Lana Wachowski")) { // <2>
            directedByLana.push(movie);
        }
        // end::reactive[]

        Assertions.assertEquals(2, directedByLana.length);
        const recent: string[] = [];
        for await (const movie of movieRepository.findByReleasedGreaterThanOrderByReleased(2000)) {
            recent.push(movie.title);
        }
        Assertions.assertEquals("The Matrix Reloaded", recent.join());
    }
}
