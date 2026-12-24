import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { BigDecimal } from "java:java.math";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Account } from "./Account";
import { BankGraph } from "./BankGraph";

@MicronautTest({ transactional: false })
export class BankGraphSpec {
    @Inject bankGraph!: BankGraph;

    @Test
    async testQueries(): Promise<void> {
        const { bankGraph } = this;
        // tag::find[]
        const bigSenders = await bankGraph.findByTransfersAmountGreaterThan(new BigDecimal(1000)); // <1>
        const connected = await bankGraph.existsPathByTransfers(1, 3); // <2>
        // end::find[]

        Assertions.assertEquals("Bob", bigSenders.map(account => account.name).join());
        Assertions.assertTrue(connected);
        Assertions.assertFalse(await bankGraph.existsPathByTransfers(3, 1));
        Assertions.assertEquals("Alice", (await bankGraph.findById(1)).orElseThrow().name);
        const transfers = await bankGraph.largeTransfers(new BigDecimal(100));
        Assertions.assertEquals("Alice,Bob", transfers.map(transfer => transfer.source).join());
    }

    @Test
    async testSave(): Promise<void> {
        const { bankGraph } = this;
        // tag::save[]
        await bankGraph.save(new Account(5, "Erin", [])); // <1>
        const erin = await bankGraph.findByNameStartsWithOrderByName("Er"); // <2>
        // end::save[]

        Assertions.assertEquals("Erin", erin.map(account => account.name).join());
        await bankGraph.deleteById(5);
        Assertions.assertTrue((await bankGraph.findById(5)).isEmpty());
    }
}
