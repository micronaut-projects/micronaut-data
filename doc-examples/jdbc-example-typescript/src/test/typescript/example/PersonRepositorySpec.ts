import { PredicateSpecification } from "java:io.micronaut.data.repository.jpa.criteria";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Person } from "./Person";
import { ageIsLessThan, longNameEquals, nameEquals, PersonRepository, setNewName } from "./PersonRepository";

@MicronautTest({ transactional: false })
export class PersonRepositorySpec {
    @Inject personRepository!: PersonRepository;

    @BeforeEach
    async beforeEach(): Promise<void> {
        await this.personRepository.saveAll([
            new Person("Denis", 13, "Denis The Team Lead"),
            new Person("Josh", 22, "Josh PM")
        ]);
    }

    @AfterEach
    async afterEach(): Promise<void> {
        await this.personRepository.deleteAll();
    }

    @Test
    async testFind(): Promise<void> {
        // tag::find[]
        const denis = await this.personRepository.findOne(nameEquals("Denis"));

        const josh = await this.personRepository.findOne(longNameEquals("Josh PM"));

        const countAgeLess30 = await this.personRepository.count(ageIsLessThan(30));

        const countAgeLess20 = await this.personRepository.count(ageIsLessThan(20));

        const countAgeLess30NotDenis = await this.personRepository.count(
            ageIsLessThan(30).and(PredicateSpecification.not(nameEquals("Denis"))));

        const people = await this.personRepository.findAll(nameEquals("Denis").or(nameEquals("Josh")));
        // end::find[]

        Assertions.assertEquals("Denis The Team Lead", denis.longName);
        Assertions.assertEquals("Josh PM", josh.longName);
        Assertions.assertEquals(2, countAgeLess30);
        Assertions.assertEquals(1, countAgeLess20);
        Assertions.assertEquals(1, countAgeLess30NotDenis);
        Assertions.assertEquals(2, [...people].length);
    }

    @Test
    async testDelete(): Promise<void> {
        // tag::delete[]
        const recordsDeleted = await this.personRepository.deleteAll(nameEquals("Denis"));
        // end::delete[]
        Assertions.assertEquals(1, recordsDeleted);
        Assertions.assertEquals("Josh", await this.names());
    }

    @Test
    async testUpdate(): Promise<void> {
        // tag::update[]
        const recordsUpdated = await this.personRepository.updateAll(setNewName("Steven", nameEquals("Denis")));
        // end::update[]
        Assertions.assertEquals(1, recordsUpdated);
        Assertions.assertEquals("Josh,Steven", await this.names());
    }

    private async names(): Promise<string> {
        return [...await this.personRepository.findAll()].map(person => person.name).sort().join();
    }
}
