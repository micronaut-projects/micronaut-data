import { Pageable, Sort } from "java:io.micronaut.data.model";
import { PredicateSpecification } from "java:io.micronaut.data.repository.jpa.criteria";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { CriteriaBuilder, CriteriaDelete, Root } from "java:jakarta.persistence.criteria";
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

    // CrudRepository and the executor overload these names: each call has to reach the method for its arguments
    @Test
    async testOverloadsThatRead(): Promise<void> {
        const repository = this.personRepository;
        const denis = nameEquals("Denis");
        const byName = Sort.of(Sort.Order.desc("name"));
        Assertions.assertEquals(2, await repository.count());
        Assertions.assertEquals(1, await repository.count(denis));
        Assertions.assertEquals(2, [...await repository.findAll()].length);
        Assertions.assertEquals("Denis", [...await repository.findAll(denis)].map(person => person.name).join());
        Assertions.assertEquals("Josh,Denis", [...await repository.findAll(ageIsLessThan(30), byName)].map(person => person.name).join());
        const page = await repository.findAll(ageIsLessThan(30), Pageable.from(0, 1));
        Assertions.assertEquals(1, page.getContent().size());
        Assertions.assertEquals(2, page.getTotalSize());
        const josh = await repository.findOne((root, criteriaBuilder) => criteriaBuilder.equal(root.get("name"), "Josh"));
        Assertions.assertEquals("Josh PM", josh.longName);
    }

    @Test
    async testOverloadsThatUpdate(): Promise<void> {
        const repository = this.personRepository;
        const people = [...await repository.findAll()];
        people.forEach(person => person.age += 1);
        await repository.updateAll(people);
        Assertions.assertEquals(1, await repository.count(ageIsLessThan(15)));
        Assertions.assertEquals(0, await repository.count(ageIsLessThan(14)));

        const updated = await repository.updateAll((root, query, criteriaBuilder) => {
            query.set(root.get("name"), "Steven");
            return criteriaBuilder.equal(root.get("name"), "Denis");
        });
        Assertions.assertEquals(1, updated);
        Assertions.assertEquals("Josh,Steven", await this.names());
    }

    @Test
    async testOverloadsThatDelete(): Promise<void> {
        const repository = this.personRepository;
        await repository.saveAll([new Person("Ann", 40, "Ann"), new Person("Bob", 41, "Bob"), new Person("Zoe", 42, "Zoe")]);
        await repository.deleteAll([...await repository.findAll(nameEquals("Ann"))]);
        Assertions.assertEquals("Bob,Denis,Josh,Zoe", await this.names());

        const twoParameters = await repository.deleteAll((root, criteriaBuilder) => criteriaBuilder.equal(root.get("name"), "Bob"));
        Assertions.assertEquals(1, twoParameters);
        Assertions.assertEquals("Denis,Josh,Zoe", await this.names());

        const threeParameters = await repository.deleteAll(
            (root: Root<Person>, query: CriteriaDelete<Person>, criteriaBuilder: CriteriaBuilder) => criteriaBuilder.equal(root.get("name"), "Zoe"));
        Assertions.assertEquals(1, threeParameters);
        Assertions.assertEquals("Denis,Josh", await this.names());

        await repository.deleteAll();
        Assertions.assertEquals(0, await repository.count());
    }

    private async names(): Promise<string> {
        return [...await this.personRepository.findAll()].map(person => person.name).sort().join();
    }
}
