import { Embeddable, GeneratedValue, Id, MappedEntity, Relation } from "java:io.micronaut.data.annotation";
import { ETaggable, ETagValue, GeneratedETag } from "java:io.micronaut.data.annotation.sql";
import type { int, long } from "micronaut";

// tag::generated-etag[]
@Embeddable
export class BookDetails {
    constructor(
        readonly pages: int,
        @ETagValue({ exclude: true }) readonly chapters: int
    ) {
    }
}

@MappedEntity("etag_book")
@ETaggable
export class ETagBook {
    @Id
    @GeneratedValue
    id: long | null = null;

    @GeneratedETag
    etag: string | null = null;

    constructor(
        public title: string,
        @Relation(Relation.Kind.EMBEDDED) public bookDetails: BookDetails
    ) {
    }
}
// end::generated-etag[]
