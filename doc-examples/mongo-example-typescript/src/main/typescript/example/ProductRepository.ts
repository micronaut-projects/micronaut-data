import { Join } from "java:io.micronaut.data.annotation";
import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { provided } from "micronaut";
import { Product } from "./Product";

// tag::join[]
export interface ProductRepository extends CrudRepository<Product, ObjectId> {
}

@MongoRepository
export abstract class ProductRepository {
    @Join("manufacturer") // <1>
    list(): Promise<Product[]> {
        return provided();
    }
}
// end::join[]
