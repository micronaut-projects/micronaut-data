// tag::repository[]
import { Id } from "java:io.micronaut.data.annotation";
import { MongoAggregateQuery, MongoDeleteQuery, MongoFindQuery, MongoRepository, MongoUpdateQuery } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { provided } from "micronaut";
import type { int } from "micronaut";
import { Book } from "./Book";

export interface BookRepository extends CrudRepository<Book, ObjectId> { // <2>
}

@MongoRepository // <1>
export abstract class BookRepository {
    abstract find(title: string): Promise<Book | null>;
// end::repository[]

    // tag::update[]
    updatePages(@Id id: ObjectId, pages: int): Promise<void> {
        return provided();
    }

    updateTitle(@Id id: ObjectId, title: string): Promise<void> {
        return provided();
    }
    // end::update[]

    // tag::custom[]
    @MongoFindQuery({ filter: "{title:{$regex: :t}}", sort: "{title: 1}" })
    customFind(t: string): Promise<Book[]> {
        return provided();
    }

    @MongoAggregateQuery("[{$match: {title:{$regex: :t}}}, {$sort: {title: 1}}, {$project: {title: 1, pages: 1}}]")
    customAggregate(t: string): Promise<Book[]> {
        return provided();
    }

    @MongoUpdateQuery({ filter: "{title:{$regex: :t}}", update: "{$set:{pages: 100}}" })
    customUpdate(t: string): Promise<void> {
        return provided();
    }

    @MongoDeleteQuery({ filter: "{title:{$regex: :t}}", collation: "{locale:'en_US', numericOrdering:true}" })
    customDelete(t: string): Promise<void> {
        return provided();
    }
    // end::custom[]
// tag::repository[]
}
// end::repository[]
