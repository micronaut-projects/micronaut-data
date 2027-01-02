import { PartitionKey } from "java:com.azure.cosmos.models";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, BeforeEach, Test } from "java:org.junit.jupiter.api";
import { Address } from "./Address";
import { Child } from "./Child";
import { Family } from "./Family";
import { childrenContainGender, FamilyRepository, tagsContain } from "./FamilyRepository";
import { GenderAware } from "./GenderAware";
import { Pet, PetType } from "./Pet";

@MicronautTest
export class FamilyRepositorySpec {
    @Inject familyRepository!: FamilyRepository;

    @BeforeEach
    async setup(): Promise<void> {
        const andersen = new Family("AndersenFamily", "Andersen");
        andersen.address = new Address("WA", "King", "Seattle");
        andersen.tags = ["customer", "vip"];
        const henriette = new Child("Henriette", "female", 5);
        henriette.pets = [new Pet("Fluffy", PetType.HAMSTER)];
        andersen.children = [henriette];
        await this.familyRepository.save(andersen);
    }

    @AfterEach
    async cleanup(): Promise<void> {
        await this.familyRepository.deleteAll();
    }

    @Test
    async testRelations(): Promise<void> {
        const { familyRepository } = this;
        Assertions.assertEquals(1, (await familyRepository.findByAddressStateAndAddressCityOrderByAddressCity("WA", "Seattle")).length);
        Assertions.assertEquals(1, (await familyRepository.findByChildrenPetsType(PetType.HAMSTER)).length);
        const [child] = await familyRepository.findChildrenByChildrenPetsGivenName("Fluffy");
        Assertions.assertEquals("Henriette", child.firstName);
    }

    @Test
    async testArrayContains(): Promise<void> {
        const { familyRepository } = this;
        Assertions.assertEquals(1, (await familyRepository.findByTagsArrayContains("vip")).length);
        Assertions.assertEquals(1, [...await familyRepository.findAll(tagsContain("customer"))].length);
        Assertions.assertEquals(1, [...await familyRepository.findAll(childrenContainGender(new GenderAware("female")))].length);
    }

    @Test
    async testPartitionKey(): Promise<void> {
        const { familyRepository } = this;
        const partitionKey = new PartitionKey("Andersen");
        await familyRepository.updateRegistered("AndersenFamily", true, partitionKey);
        Assertions.assertTrue((await familyRepository.queryById("AndersenFamily", partitionKey)).orElseThrow().registered);
        await familyRepository.removeById("AndersenFamily", partitionKey);
        Assertions.assertEquals(0, await familyRepository.count());
    }
}
