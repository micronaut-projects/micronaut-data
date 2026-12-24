import { Id } from "java:io.micronaut.data.annotation";
import { CosmosRepository } from "java:io.micronaut.data.cosmos.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { int } from "micronaut";
import { Book } from "./Book";

// tag::repository[]
export interface BookRepository extends CrudRepository<Book, string> { // <2>
}

@CosmosRepository // <1>
export abstract class BookRepository {
    abstract find(title: string): Promise<Book | null>;
// end::repository[]

    // tag::update[]
    updatePages(@Id id: string, pages: int): Promise<void> {
        return provided();
    }

    updateTitle(@Id id: string, title: string): Promise<void> {
        return provided();
    }
    // end::update[]
// tag::repository[]
}
// end::repository[]
