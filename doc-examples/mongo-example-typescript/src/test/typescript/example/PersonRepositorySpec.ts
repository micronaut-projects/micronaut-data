import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Person } from "./Person";
import { interestsContains, nameEquals, PersonRepository } from "./PersonRepository";

@MicronautTest({ transactional: false })
export class PersonRepositorySpec {
    @Inject personRepository!: PersonRepository;

    @BeforeEach
    async beforeEach(): Promise<void> {
        await this.personRepository.saveAll([
            new Person("Denis", 13),
            new Person("Josh", 22, ["sports", "music", "hiking"])
        ]);
    }

    @AfterEach
    async afterEach(): Promise<void> {
        await this.personRepository.deleteAll();
    }

    @Test
    async testSpecifications(): Promise<void> {
        Assertions.assertEquals(13, (await this.personRepository.findOne(nameEquals("Denis"))).age);
        Assertions.assertEquals(1, await this.personRepository.deleteAll(nameEquals("Denis")));
        Assertions.assertEquals(1, await this.personRepository.count());
    }

    @Test
    async testArrayContains(): Promise<void> {
        const people = await this.personRepository.findByInterestsCollectionContains("sports");
        Assertions.assertEquals("Josh", people.map(person => person.name).join());
        Assertions.assertEquals("sports,music,hiking", [...people[0].interests].join());
        Assertions.assertEquals(0, (await this.personRepository.findByInterestsCollectionContains("flying")).length);

        const hikers = [...await this.personRepository.findAll(interestsContains("hiking"))];
        Assertions.assertEquals("Josh", hikers.map(person => person.name).join());
    }
}
