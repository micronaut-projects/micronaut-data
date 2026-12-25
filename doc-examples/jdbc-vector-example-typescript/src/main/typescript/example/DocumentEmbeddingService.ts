import { DoubleVector } from "java:io.micronaut.data.model.vector";
import { Singleton } from "java:jakarta.inject";
import { DocumentEmbeddingRepository } from "./DocumentEmbeddingRepository";

@Singleton
export class DocumentEmbeddingService {
    constructor(private readonly repository: DocumentEmbeddingRepository) {
    }

    async saveOne(): Promise<void> {
        // tag::create_vector[]
        const vec = new DoubleVector([0.1, 0.2, 0.3]);
        await this.repository.store(vec);
        // end::create_vector[]
    }
}
