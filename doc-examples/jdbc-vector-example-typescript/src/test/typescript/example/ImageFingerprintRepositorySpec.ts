import { BinaryVector } from "java:io.micronaut.data.model.vector";
import { ScoringFunction } from "java:io.micronaut.data.model.vector.search";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ImageFingerprint } from "./ImageFingerprint";
import { ImageFingerprintRepository } from "./ImageFingerprintRepository";

@MicronautTest({ transactional: false })
export class ImageFingerprintRepositorySpec {
    @Inject repository!: ImageFingerprintRepository;

    @Test
    async searchBinaryVectors(): Promise<void> {
        const { repository } = this;
        await repository.deleteAll();
        // tag::binary_vector[]
        const sunset = new BinaryVector(new Uint8Array([0xFF, 0x00])); // bits packed 8 per byte
        const sunsetCropped = BinaryVector.of(
            true, true, true, true, true, true, true, true,
            false, false, false, false, false, false, false, true);
        // end::binary_vector[]
        const forest = new BinaryVector(new Uint8Array([0x00, 0xFF]));
        await repository.save(new ImageFingerprint("sunset", sunset));
        await repository.save(new ImageFingerprint("sunset-cropped", sunsetCropped));
        await repository.save(new ImageFingerprint("forest", forest));

        // tag::binary_search[]
        const similar = (await repository.searchTop3ByHashNear(sunset, 4)).results();
        // end::binary_search[]
        Assertions.assertEquals("sunset 0,sunset-cropped 1",
            [...similar].map(hit => `${hit.entity().name} ${hit.score().value()}`).join());

        const jaccard = [...(await repository.searchTop2ByHashNear(sunset, 1, ScoringFunction.JACCARD)).results()];
        Assertions.assertEquals("sunset-cropped", jaccard[1].entity().name);
        Assertions.assertEquals(1 / 9, jaccard[1].score().value(), 1e-6);
    }
}
