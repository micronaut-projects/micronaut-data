import { Neo4jRepositoryOperations } from "java:io.micronaut.data.neo4j.operations";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { BigDecimal } from "java:java.math";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Money } from "./Money";
import { Person } from "./Person";
import { PersonRepository } from "./PersonRepository";

@MicronautTest({ transactional: false })
export class OperationsSpec {
    @Inject operations!: Neo4jRepositoryOperations;

    @Inject personRepository!: PersonRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.personRepository.deleteAll();
    }

    @Test
    async testExecuteQuery(): Promise<void> {
        const { operations, personRepository } = this;
        await personRepository.save(new Person("Keanu Reeves", 1964));

        // tag::executeQuery[]
        const rows = operations.executeQuery("MATCH (p:Person) RETURN p.name AS name", {}); // <1>
        const people = operations.executeQuery("MATCH (p:Person) RETURN p", {}, Person); // <2>
        // end::executeQuery[]

        Assertions.assertEquals("Keanu Reeves", [...rows][0].get("name"));
        Assertions.assertEquals("Keanu Reeves", [...people][0].name);
    }

    @Test
    testEncoder(): void {
        const { operations } = this;
        // tag::encode[]
        const price = new Money(new BigDecimal("9.99"), "EUR");
        const rows = operations.executeQuery("RETURN $price.currency AS currency", { price }); // <1>
        // end::encode[]

        Assertions.assertEquals("EUR", [...rows][0].get("currency"));
        const [amount] = operations.executeQuery("RETURN $price.amount AS amount", { price });
        Assertions.assertEquals("9.99", amount.get("amount"));
    }
}
