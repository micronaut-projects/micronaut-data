import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { BigDecimal } from "java:java.math";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Account } from "./Account";
import { BankGraph } from "./BankGraph";

@MicronautTest({ transactional: false })
export class BankGraphSpec {
    @Inject bankGraph!: BankGraph;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.bankGraph.deleteById(5);
    }

    @Test
    async testReactive(): Promise<void> {
        const { bankGraph } = this;
        // tag::reactive[]
        await bankGraph.save(new Account(5, "Erin", [])); // <1>

        const bigSenders: string[] = [];
        for await (const account of bankGraph.findByTransfersAmountGreaterThan(new BigDecimal(1000))) { // <2>
            bigSenders.push(account.name);
        }
        // end::reactive[]

        Assertions.assertEquals("Bob", bigSenders.join());
        Assertions.assertEquals("Erin", (await bankGraph.findById(5))!.name);
        Assertions.assertTrue((await bankGraph.existsPathByTransfers(1, 3))!);
    }
}
