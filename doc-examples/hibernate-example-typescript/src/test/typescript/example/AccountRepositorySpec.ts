import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Account } from "./Account";
import { AccountRepository } from "./AccountRepository";

@MicronautTest
export class AccountRepositorySpec {
    @Inject accountRepository!: AccountRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.accountRepository.deleteAll();
    }

    @Test
    async testThePasswordIsEncodedBeforeTheAccountIsPersisted(): Promise<void> {
        const { id } = await this.accountRepository.save(new Account("fred", "secret"));
        const account = (await this.accountRepository.findById(id!)).orElseThrow();
        Assertions.assertEquals("c2VjcmV0", account.password);
    }

    @Test
    async testTheUsernameIsValidatedByTheListener(): Promise<void> {
        await assertRejected(this.accountRepository.save(new Account("Fred!", "secret")), "Invalid username");
        Assertions.assertEquals(0, await this.accountRepository.count());
    }

    @Test
    async testTheAccountAndTheIdAreValidated(): Promise<void> {
        await assertRejected(this.accountRepository.save(new Account("", "secret")), "must not be blank");
        await assertRejected(this.accountRepository.findById(-1), "must be greater than or equal to 0");
    }
}

async function assertRejected(result: Promise<unknown>, message: string): Promise<void> {
    try {
        await result;
    } catch (e) {
        Assertions.assertTrue(String(e).includes(message), String(e));
        return;
    }
    Assertions.fail(`Expected: ${message}`);
}
