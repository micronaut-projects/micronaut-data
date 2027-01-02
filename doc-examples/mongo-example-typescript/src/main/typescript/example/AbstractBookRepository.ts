import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { Book } from "./Book";

export interface AbstractBookRepository extends CrudRepository<Book, ObjectId> {
}

@MongoRepository
export abstract class AbstractBookRepository {
    abstract findByTitle(title: string): Promise<Book[]>;
}
