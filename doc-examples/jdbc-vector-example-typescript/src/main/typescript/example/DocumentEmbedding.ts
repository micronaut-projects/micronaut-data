import { GeneratedValue, Id, MappedEntity, VectorIndex, VectorIndexType } from "java:io.micronaut.data.annotation";
import { Vector } from "java:io.micronaut.data.model.vector";
import { Column } from "java:jakarta.persistence";
import type { long } from "micronaut";

@MappedEntity("document_embedding")
export class DocumentEmbedding {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        @VectorIndex({
            vectorIndexType: VectorIndexType.IVF,
            distanceType: VectorIndexType.DistanceType.COSINE,
            accuracy: 90
        })
        @Column({ length: 3 })
        readonly embedding: Vector
    ) {
    }
}
