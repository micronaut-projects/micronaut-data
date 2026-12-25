import { Id, MappedEntity, Relation, Transient } from "java:io.micronaut.data.annotation";
import { ETag, PartitionKey } from "java:io.micronaut.data.cosmos.annotation";
import { Date } from "java:java.util";
import { Address } from "./Address";
import { Child } from "./Child";

// tag::relations[]
@MappedEntity
export class Family {
    @Id
    id: string;

    @PartitionKey
    lastName: string;

    @Relation(Relation.Kind.EMBEDDED)
    address: Address | null = null;

    @Relation(Relation.Kind.ONE_TO_MANY)
    children: Child[] = [];
    // end::relations[]
    //...

    registered: boolean = false;

    registeredDate: Date | null = null;

    tags: string[] | null = null;

    // tag::locking[]
    @ETag
    documentVersion: string | null = null;
    // end::locking[]

    @Transient
    comment: string | null = null;

    constructor(id: string, lastName: string) {
        this.id = id;
        this.lastName = lastName;
    }
}
