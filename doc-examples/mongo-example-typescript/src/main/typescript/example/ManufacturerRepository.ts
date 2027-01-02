import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { GenericRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { Manufacturer } from "./Manufacturer";

export interface ManufacturerRepository extends GenericRepository<Manufacturer, ObjectId> {
}

@MongoRepository
export abstract class ManufacturerRepository {
    abstract save(name: string): Promise<Manufacturer>;

    abstract deleteAll(): Promise<void>;
}
