import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { BinaryVector } from "java:io.micronaut.data.model.vector";
import { ScoringFunction, SearchResults } from "java:io.micronaut.data.model.vector.search";
import { CrudRepository } from "java:io.micronaut.data.repository";
import type { long } from "micronaut";
import { ImageFingerprint } from "./ImageFingerprint";

export interface ImageFingerprintRepository extends CrudRepository<ImageFingerprint, long> {
}

@JdbcRepository({ dialect: Dialect.ORACLE })
export abstract class ImageFingerprintRepository {
    // Binary vectors are compared with HAMMING distance by default
    abstract searchTop3ByHashNear(hash: BinaryVector, maxDistance: number): Promise<SearchResults<ImageFingerprint>>;

    // Pass ScoringFunction.JACCARD to compare them with Jaccard distance instead
    abstract searchTop2ByHashNear(hash: BinaryVector, maxDistance: number,
                                  scoring: ScoringFunction): Promise<SearchResults<ImageFingerprint>>;
}
