import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Pet } from "./Pet";
import { PetRepository } from "./PetRepository";

@MicronautTest({ transactional: false })
export class PetRepositorySpec {
    @Inject petRepository!: PetRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.petRepository.deleteAll();
    }

    @Test
    async testSchemaless(): Promise<void> {
        const { petRepository } = this;
        // tag::schemaless[]
        const dino = new Pet("Dino");
        dino.attributes.goesInPatch = true; // <1>
        dino.attributes.legs = 4;
        await petRepository.save(dino);

        const found = (await petRepository.findById("Dino")).orElseThrow();
        const goesInPatch = found.attributes.goesInPatch; // <2>
        const inPatch = await petRepository.findByGoesInPatch(true); // <3>
        // end::schemaless[]

        Assertions.assertEquals(true, goesInPatch);
        Assertions.assertEquals(4, found.attributes.legs);
        Assertions.assertEquals("Dino", inPatch.map(pet => pet.name).join());
    }

    @Test
    async testDynamicRelationships(): Promise<void> {
        const { petRepository } = this;
        // tag::dynamicRelationships[]
        const dino = new Pet("Dino");
        dino.related.PLAYS_WITH = [new Pet("Hoppy")]; // <1>
        await petRepository.save(dino); // <2>

        const found = (await petRepository.findById("Dino")).orElseThrow();
        const playsWith = found.related.PLAYS_WITH; // <3>
        // end::dynamicRelationships[]

        Assertions.assertEquals("Hoppy", playsWith.map(pet => pet.name).join());
    }
}
