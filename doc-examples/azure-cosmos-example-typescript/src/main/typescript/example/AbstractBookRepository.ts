import { CosmosRepository } from "java:io.micronaut.data.cosmos.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Book } from "./Book";

export interface AbstractBookRepository extends CrudRepository<Book, string> {
}

@CosmosRepository
export abstract class AbstractBookRepository {
    abstract findByTitle(title: string): Promise<Book[]>;
}
