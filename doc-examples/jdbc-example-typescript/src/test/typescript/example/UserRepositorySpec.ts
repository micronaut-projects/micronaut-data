import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { User } from "./User";
import { UserRepository } from "./UserRepository";
import { UserRepositoryWithWhere } from "./UserRepositoryWithWhere";

@MicronautTest
export class UserRepositorySpec {
    @Inject userRepository!: UserRepository;
    @Inject userRepositoryWithWhere!: UserRepositoryWithWhere;

    @Test
    async testSoftDelete(): Promise<void> {
        const [fred, bob, joe] = [...await this.userRepository.saveAll([new User("Fred"), new User("Bob"), new User("Joe")])];

        await this.userRepository.deleteById(joe.id!);

        Assertions.assertEquals(2, await this.userRepository.count());
        Assertions.assertTrue(await this.userRepository.existsById(fred.id!));
        Assertions.assertTrue(await this.userRepository.existsById(bob.id!));
        Assertions.assertFalse(await this.userRepository.existsById(joe.id!));

        const disabled = await this.userRepository.findDisabled();
        Assertions.assertEquals("Joe", disabled.map(user => user.userName).join());
        const disabledWithWhere = await this.userRepositoryWithWhere.findAll();
        Assertions.assertEquals("Joe", disabledWithWhere.map(user => user.userName).join());
    }
}
