import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Account } from "./Account";
import { AccountRawQueryRepository, AccountRepository } from "./AccountRepository";

@MicronautTest({ transactional: false })
export class AccountRepositorySpec {
    @Inject accountRepository!: AccountRepository;
    @Inject rawQueryRepository!: AccountRawQueryRepository;

    @Test
    async testReservationUpdate(): Promise<void> {
        const account = await this.accountRepository.save(new Account("Current", 100));

        Assertions.assertEquals(1, await this.accountRepository.reserveIncrementBalance(account.id!, 25));
        Assertions.assertEquals(125, (await this.accountRepository.findById(account.id!)).orElseThrow().balance);

        Assertions.assertEquals(1, await this.rawQueryRepository.reserveBalance(account.id!, 5));
        Assertions.assertEquals(130, (await this.accountRepository.findById(account.id!)).orElseThrow().balance);
    }
}
