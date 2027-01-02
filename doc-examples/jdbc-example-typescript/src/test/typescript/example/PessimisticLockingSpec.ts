import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { AccountBalance } from "./AccountBalance";
import { AccountBalanceRepository } from "./AccountBalanceRepository";
import { ManufacturerRepository } from "./ManufacturerRepository";
import { Product } from "./Product";
import { ProductLockingRepository } from "./ProductLockingRepository";

@MicronautTest({ transactional: false })
export class PessimisticLockingSpec {
    @Inject accountBalanceRepository!: AccountBalanceRepository;

    @Inject productLockingRepository!: ProductLockingRepository;

    @Inject manufacturerRepository!: ManufacturerRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.accountBalanceRepository.deleteAll();
        await this.productLockingRepository.deleteAll();
        await this.manufacturerRepository.deleteAll();
    }

    @Test
    async concurrentUpdatesDoNotLoseWrites(): Promise<void> {
        const id = (await this.accountBalanceRepository.save(new AccountBalance(100n))).id!;
        const updates: Promise<void>[] = [];
        for (let i = 0; i < 20; i++) {
            updates.push(this.accountBalanceRepository.addToBalance(id, 10n));
        }
        await Promise.all(updates);

        const account = (await this.accountBalanceRepository.findById(id)).orElseThrow();
        Assertions.assertEquals("300", String(account.balance));
    }

    @Test
    async findMethodsForUpdate(): Promise<void> {
        const apple = await this.manufacturerRepository.save("Apple");
        const macBook = await this.productLockingRepository.save(new Product("MacBook", apple));
        await this.productLockingRepository.save(new Product("iPhone", apple));

        const found = await this.productLockingRepository.findByIdForUpdate(macBook.id!);
        Assertions.assertEquals("Apple", found!.manufacturer!.name);

        const ordered = await this.productLockingRepository.findAllOrderByNameForUpdate();
        Assertions.assertEquals("MacBook,iPhone", ordered.map(product => product.name).join());

        const byName = await this.productLockingRepository.findByNameForUpdate("iPhone");
        Assertions.assertEquals("iPhone", byName.map(product => product.name).join());
    }
}
