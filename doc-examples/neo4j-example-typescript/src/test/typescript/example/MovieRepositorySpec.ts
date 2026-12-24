import { Pageable, Sort } from "java:io.micronaut.data.model";
import { Neo4jRepositoryOperations } from "java:io.micronaut.data.neo4j.operations";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Movie } from "./Movie";
import { MovieRepository } from "./MovieRepository";
import { MovieSpecificationRepository } from "./MovieSpecificationRepository";
import { connectedTo, directedBy, releasedAfter, withRoles } from "./MovieSpecifications";
import { Person } from "./Person";
import { PersonRepository } from "./PersonRepository";
import { Role } from "./Role";

@MicronautTest({ transactional: false })
export class MovieRepositorySpec {
    @Inject movieRepository!: MovieRepository;

    @Inject personRepository!: PersonRepository;

    @Inject movieSpecificationRepository!: MovieSpecificationRepository;

    @Inject operations!: Neo4jRepositoryOperations;

    @BeforeEach
    async setup(): Promise<void> {
        const { movieRepository } = this;
        // tag::save[]
        const keanu = new Person("Keanu Reeves", 1964);
        const carrie = new Person("Carrie-Anne Moss", 1967);
        const lana = new Person("Lana Wachowski", 1965);

        const matrix = new Movie("The Matrix", "Welcome to the Real World", 1999);
        matrix.roles = [new Role(["Neo"], keanu), new Role(["Trinity"], carrie)];
        matrix.directors = [lana];

        const saved = await movieRepository.save(matrix); // <1>
        // end::save[]
        const savedKeanu = saved.roles[0].person;
        const reloaded = new Movie("The Matrix Reloaded", "Free your mind", 2003);
        reloaded.roles = [new Role(["Neo"], savedKeanu)];
        reloaded.directors = saved.directors;
        await movieRepository.save(reloaded);
        const speed = new Movie("Speed", "Get ready for rush hour", 1994);
        speed.roles = [new Role(["Jack Traven"], savedKeanu)];
        await movieRepository.save(speed);
    }

    @AfterEach
    async cleanup(): Promise<void> {
        await this.movieRepository.deleteAll();
        await this.personRepository.deleteAll();
    }

    @Test
    async testFinders(): Promise<void> {
        const { movieRepository } = this;
        // tag::find[]
        const recent = await movieRepository.findByReleasedGreaterThanOrderByReleased(1995);
        const older = await movieRepository.countByReleasedLessThan(2000);
        const page = await movieRepository.findByReleasedGreaterThan(1990, Pageable.from(0, 2, Sort.of(Sort.Order.asc("title"))));
        // end::find[]

        Assertions.assertEquals("The Matrix,The Matrix Reloaded", titles(recent));
        Assertions.assertEquals(2, older);
        Assertions.assertEquals(3, page.getTotalSize());
        Assertions.assertEquals("Speed,The Matrix", titles(page.getContent()));
        Assertions.assertTrue([...page].every(movie => movie instanceof Movie));
        Assertions.assertEquals(2, (await movieRepository.findByTitleContainsIgnoreCase("matrix")).length);
    }

    @Test
    async testTraversal(): Promise<void> {
        const { movieRepository } = this;
        // tag::traverse[]
        const directedByLana = await movieRepository.findByDirectorsName("Lana Wachowski");
        const withKeanu = await movieRepository.findByRolesPersonName("Keanu Reeves");
        // end::traverse[]

        Assertions.assertEquals(2, directedByLana.length);
        Assertions.assertEquals(3, withKeanu.length);
    }

    @Test
    async testJoin(): Promise<void> {
        const { movieRepository } = this;
        // tag::fetch[]
        const matrix = (await movieRepository.findByTitle("The Matrix"))!;
        const neo = matrix.roles.find(role => role.person.name === "Keanu Reeves")!;
        // end::fetch[]

        Assertions.assertEquals("Neo", neo.roles.join());
        Assertions.assertEquals("Lana Wachowski", matrix.directors[0].name);
    }

    @Test
    async testNestedJoin(): Promise<void> {
        const { movieRepository } = this;
        const lilly = new Person("Lilly Wachowski", 1967);
        lilly.follows = [new Person("Lana Wachowski", 1965)];
        const bound = new Movie("Bound", "In the end, it's all about the money", 1996);
        bound.directors = [await this.personRepository.save(lilly)];
        await movieRepository.save(bound);

        // tag::nestedFetch[]
        const [fetched] = await movieRepository.findByReleased(1996);
        const followed = fetched.directors[0].follows[0]; // <1>
        // end::nestedFetch[]

        Assertions.assertEquals("Lana Wachowski", followed.name);
    }

    @Test
    async testProjections(): Promise<void> {
        const { movieRepository } = this;
        Assertions.assertEquals("Speed,The Matrix,The Matrix Reloaded", (await movieRepository.findTitleByReleasedGreaterThanOrderByTitle(1990)).join());
        Assertions.assertEquals("Speed,The Matrix", (await movieRepository.findByReleasedBetween(1990, 2000)).map(summary => summary.title).sort().join());
    }

    @Test
    async testPathsToPeople(): Promise<void> {
        const { movieRepository, personRepository } = this;
        const keanu = (await personRepository.findByName("Keanu Reeves"))!;
        const lana = (await personRepository.findByName("Lana Wachowski"))!;

        // tag::crossType[]
        const [directed] = await movieRepository.findRelationshipsByDirectors("The Matrix", lana.id!);
        const director = directed.from().name; // <1>

        const path = (await movieRepository.findShortestPathToPersonBetweenTitleAndName("Speed", "Carrie-Anne Moss"))!;
        const end = path.end(); // <2>
        // end::crossType[]

        Assertions.assertEquals("Lana Wachowski", director);
        Assertions.assertEquals("The Matrix", directed.to().title);
        Assertions.assertEquals(3, path.length());
        Assertions.assertEquals("Carrie-Anne Moss", end.name);
        Assertions.assertEquals("Speed", path.start().title);
        Assertions.assertEquals(1, (await movieRepository.findAllPathsToPerson("The Matrix", keanu.id!))[0].length());
    }

    @Test
    async testRelationshipEntities(): Promise<void> {
        const { movieRepository } = this;
        const keanu = (await this.personRepository.findByName("Keanu Reeves"))!;

        // tag::relationshipEntities[]
        const [role] = await movieRepository.findRelationshipsByRoles("The Matrix", keanu.id!);
        const characters = role.roles; // <1>
        const actor = role.person; // <2>
        // end::relationshipEntities[]

        Assertions.assertEquals("Neo", characters.join());
        Assertions.assertEquals("Keanu Reeves", actor.name);
    }

    @Test
    async testExplicitQueries(): Promise<void> {
        const { movieRepository } = this;
        await movieRepository.vote("Speed");
        const [speed] = this.operations.executeQuery("MATCH (m:Movie {title: 'Speed'}) RETURN m.votes AS votes", {});
        Assertions.assertEquals("1", String(speed.get("votes")));

        Assertions.assertEquals("Speed,The Matrix,The Matrix Reloaded", titles(await movieRepository.findMoviesActedInBy("Keanu Reeves")));
        Assertions.assertTrue(await movieRepository.existsById("Speed"));
    }

    @Test
    async testSpecifications(): Promise<void> {
        const { movieSpecificationRepository } = this;
        // tag::useSpecifications[]
        const recent = await movieSpecificationRepository.findAll(releasedAfter(1995)); // <1>
        const byLana = await movieSpecificationRepository.count(directedBy("Lana Wachowski")); // <2>
        // end::useSpecifications[]

        Assertions.assertEquals("The Matrix,The Matrix Reloaded", sortedTitles(recent));
        Assertions.assertEquals(2, byLana);
    }

    @Test
    async testGraphCriteria(): Promise<void> {
        const { movieSpecificationRepository } = this;
        // tag::useGraphCriteria[]
        const withCast = await movieSpecificationRepository.count(withRoles()); // <1>
        const nearSpeed = await movieSpecificationRepository.findAll(connectedTo("Speed", 2)); // <2>
        // end::useGraphCriteria[]

        Assertions.assertEquals(3, withCast);
        Assertions.assertEquals("The Matrix,The Matrix Reloaded", sortedTitles(nearSpeed));
    }
}

function titles(movies: Iterable<Movie>): string {
    return [...movies].map(movie => movie.title).join();
}

function sortedTitles(movies: Iterable<Movie>): string {
    return [...movies].map(movie => movie.title).sort().join();
}
