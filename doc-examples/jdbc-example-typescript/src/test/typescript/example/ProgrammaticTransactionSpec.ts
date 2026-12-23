import { TransactionOperations } from "java:io.micronaut.transaction";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Connection } from "java:java.sql";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Product } from "./Product";
import { ProductRepository } from "./ProductRepository";

@MicronautTest({ transactional: false })
export class ProgrammaticTransactionSpec {
    @Inject transactionManager!: TransactionOperations<Connection>;

    @Inject productRepository!: ProductRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.productRepository.deleteAll();
    }

    @Test
    async testAnAsyncFunctionIsCommitted(): Promise<void> {
        await this.transactionManager.executeWrite(async () => {
            await this.productRepository.save(new Product("Apple", null));
            await this.productRepository.save(new Product("Samsung", null));
        });
        Assertions.assertEquals(2, await this.productRepository.count());
    }

    @Test
    async testAnAsyncFunctionThatFailsIsRolledBack(): Promise<void> {
        let savedInTransaction = 0;
        let failure: unknown = null;
        try {
            await this.transactionManager.executeWrite(async () => {
                await this.productRepository.save(new Product("Apple", null));
                await this.productRepository.save(new Product("Samsung", null));
                savedInTransaction = await this.productRepository.count();
                throw new Error("roll back");
            });
        } catch (e) {
            failure = e;
        }
        Assertions.assertTrue(String(failure).includes("roll back"), String(failure));
        Assertions.assertEquals(2, savedInTransaction);
        Assertions.assertEquals(0, await this.productRepository.count());
    }

    @Test
    async testAFunctionThatFailsIsRolledBack(): Promise<void> {
        let failure: unknown = null;
        try {
            await this.transactionManager.executeWrite(status => {
                const ps = status.getConnection().prepareStatement("insert into product (name) values ('Apple')");
                try {
                    Assertions.assertEquals(1, ps.executeUpdate());
                } finally {
                    ps.close();
                }
                throw new Error("roll back");
            });
        } catch (e) {
            failure = e;
        }
        Assertions.assertTrue(String(failure).includes("roll back"), String(failure));
        Assertions.assertEquals(0, await this.productRepository.count());
    }
}
