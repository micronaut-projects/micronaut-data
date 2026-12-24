import { Direction } from "java:io.micronaut.data.graph.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Person } from "./Person";
import { PersonRepository } from "./PersonRepository";

@MicronautTest({ transactional: false })
export class PersonRepositorySpec {
    @Inject personRepository!: PersonRepository;

    private fred!: Person;

    private joe!: Person;

    @BeforeEach
    async setup(): Promise<void> {
        // Two people follow Joe, and each would be saved with a copy of him: his identifier makes them one node
        this.joe = await this.personRepository.save(new Person("Joe", 1973));
        const barney = new Person("Barney", 1971);
        const wilma = new Person("Wilma", 1972);
        barney.follows = [this.joe];
        wilma.follows = [this.joe];
        const fred = new Person("Fred", 1970);
        fred.follows = [barney, wilma];
        this.fred = await this.personRepository.save(fred);
    }

    @AfterEach
    async cleanup(): Promise<void> {
        await this.personRepository.deleteAll();
    }

    @Test
    async testShortestPath(): Promise<void> {
        const { personRepository, fred, joe } = this;
        // tag::shortestPath[]
        const path = (await personRepository.findShortestPath(fred, joe))!;
        for (const segment of path.segments()) { // <1>
            console.log(`${segment.start().name} -> ${segment.end().name}`);
        }
        // end::shortestPath[]

        Assertions.assertEquals(2, path.length());
        Assertions.assertEquals("Fred", path.start().name);
        Assertions.assertEquals("Joe", path.end().name);
        Assertions.assertNull(await personRepository.findShortestPathByFollows(fred.id!, joe.id!, 1));
    }

    @Test
    async testAllPaths(): Promise<void> {
        const { personRepository, fred, joe } = this;
        const paths = await personRepository.findAllPathsByFollows(fred, joe);

        Assertions.assertEquals(2, paths.length);
        Assertions.assertTrue(await personRepository.existsPathByFollows(fred, joe));
        Assertions.assertFalse(await personRepository.existsPathByFollows(joe, fred));
    }

    @Test
    async testRelationships(): Promise<void> {
        const { personRepository, fred } = this;
        const barney = (await personRepository.findByName("Barney"))!;

        Assertions.assertEquals("FOLLOWS", (await personRepository.findRelationships(fred, barney))[0].type());
        Assertions.assertEquals(4, await personRepository.countRelationshipsByFollows());
    }

    @Test
    async testLabels(): Promise<void> {
        const { personRepository } = this;
        // tag::labels[]
        const keanu = new Person("Keanu Reeves", 1964);
        keanu.labels.add("Actor"); // <1>
        await personRepository.save(keanu);

        const labels = (await personRepository.findByName("Keanu Reeves"))!.labels; // <2>
        // end::labels[]

        Assertions.assertEquals("Actor", [...labels].join());
    }

    @Test
    async testPathDirection(): Promise<void> {
        const { personRepository, fred, joe } = this;
        // tag::pathDirection[]
        const follows = await personRepository.hasPathByFollows(fred, joe, Direction.OUTGOING);
        const followedBy = await personRepository.hasPathByFollows(joe, fred, Direction.INCOMING);
        // end::pathDirection[]

        Assertions.assertTrue(follows);
        Assertions.assertTrue(followedBy);
        Assertions.assertFalse(await personRepository.hasPathByFollows(joe, fred, Direction.OUTGOING));
        Assertions.assertTrue(await personRepository.hasPathByFollows(joe, fred, Direction.UNDIRECTED));
    }

    @Test
    async testCascade(): Promise<void> {
        const { personRepository } = this;
        // tag::cascade[]
        const keanu = await personRepository.save(new Person("Keanu Reeves", 1964)); // <1>
        const carrie = new Person("Carrie-Anne Moss", 1967);
        carrie.knows = [keanu]; // <2>
        await personRepository.save(carrie);
        // end::cascade[]

        Assertions.assertEquals("Carrie-Anne Moss", (await personRepository.findByKnowsName("Keanu Reeves")).map(person => person.name).join());
        Assertions.assertEquals(1964, (await personRepository.findByName("Keanu Reeves"))!.born);
    }

    @Test
    async testPathOptions(): Promise<void> {
        const { personRepository } = this;
        Assertions.assertEquals("Joe", (await personRepository.findShortestPathByFollowsBetweenName("Fred", "Joe", 3))!.end().name);
        Assertions.assertTrue(await personRepository.existsPathByFollowsBetweenName("Joe", "Fred"));
    }
}
