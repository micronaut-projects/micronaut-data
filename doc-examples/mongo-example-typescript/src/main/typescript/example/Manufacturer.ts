import { GeneratedValue, Id, MappedEntity } from "java:io.micronaut.data.annotation";
import { ObjectId } from "java:org.bson.types";

@MappedEntity("${mapping.custom.manufacturer}")
export class Manufacturer {
    @Id
    @GeneratedValue
    id: ObjectId | null = null;

    constructor(readonly name: string) {
    }
}
