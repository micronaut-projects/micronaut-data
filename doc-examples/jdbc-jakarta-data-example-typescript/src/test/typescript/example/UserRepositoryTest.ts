import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Limit } from "java:jakarta.data";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { User } from "./User";
import { UserRepository } from "./UserRepository";

@MicronautTest({ transactional: false })
export class UserRepositoryTest {
    @Inject userRepository!: UserRepository;

    @BeforeEach
    async setup(): Promise<void> {
        await this.userRepository.insert(new User("Zoe", "Adams", "zoe@example.com", 41, "ACTIVE", "Sales"));
        await this.userRepository.save(new User("Bob", "Smith", "bob@example.com", 30, "ACTIVE", "Sales"));
        await this.userRepository.save(new User("Ann", "Smith", "ann@example.com", 25, "LOCKED", "Support"));
    }

    @AfterEach
    async cleanup(): Promise<void> {
        for (const user of await this.userRepository.findAll()) {
            await this.userRepository.delete(user);
        }
        Assertions.assertEquals("", names(await this.userRepository.findAll()));
    }

    @Test
    async testAnnotatedMethods(): Promise<void> {
        Assertions.assertEquals("Zoe,Ann,Bob", names(await this.userRepository.findAll()));
        Assertions.assertEquals("Bob", names(await this.userRepository.byEmail("bob@example.com")));
        Assertions.assertEquals("Ann", names(await this.userRepository.findByCustomQuery("LOCKED")));
        Assertions.assertEquals("Ann", names(await this.userRepository.findByDepartment("Support")));

        const ann = (await this.userRepository.findByEmail("ann@example.com"))!;
        ann.status = "ACTIVE";
        await this.userRepository.update(ann);
        Assertions.assertEquals(3, await this.userRepository.countByStatus("ACTIVE"));
    }

    @Test
    async testMethodsByName(): Promise<void> {
        Assertions.assertEquals(2, (await this.userRepository.findByLastName("Smith")).length);
        Assertions.assertEquals(1, (await this.userRepository.findByFirstName("Bob", Limit.of(10))).length);
        Assertions.assertEquals(0, (await this.userRepository.findByFirstName("Bob", Limit.range(21, 30))).length);
        Assertions.assertEquals(2, (await this.userRepository.findByAgeGreaterThan(26)).length);
        Assertions.assertEquals(2, await this.userRepository.countByStatus("ACTIVE"));
        Assertions.assertTrue(await this.userRepository.existsByEmail("ann@example.com"));
        Assertions.assertNull(await this.userRepository.findByEmail("nobody@example.com"));

        await this.userRepository.deleteByLastName("Smith");
        Assertions.assertEquals("Zoe", names(await this.userRepository.findAll()));
    }
}

function names(users: User[]): string {
    return [...users].map(user => user.firstName).join();
}
