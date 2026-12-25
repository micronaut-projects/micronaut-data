import { GeneratedValue, Id, MappedEntity, VectorIndex, VectorIndexType, VectorStorage } from "java:io.micronaut.data.annotation";
import { BinaryVector } from "java:io.micronaut.data.model.vector";
import type { long } from "micronaut";

@MappedEntity("image_fingerprint")
export class ImageFingerprint {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        readonly name: string,
        @VectorStorage({ length: 16 }) // VECTOR(16, BINARY): 16 bits
        @VectorIndex({ vectorIndexType: VectorIndexType.IVF, distanceType: VectorIndexType.DistanceType.HAMMING })
        readonly hash: BinaryVector
    ) {
    }
}
