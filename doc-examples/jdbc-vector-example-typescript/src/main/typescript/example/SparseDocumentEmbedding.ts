import { GeneratedValue, Id, MappedEntity, VectorShape, VectorStorage } from "java:io.micronaut.data.annotation";
import { Vector } from "java:io.micronaut.data.model.vector";
import type { long } from "micronaut";

@MappedEntity("sparse_document_embedding")
export class SparseDocumentEmbedding {
    @Id
    @GeneratedValue
    id: long | null = null;

    constructor(
        @VectorStorage({ length: 5, shape: VectorShape.SPARSE })
        readonly embedding: Vector
    ) {
    }
}
