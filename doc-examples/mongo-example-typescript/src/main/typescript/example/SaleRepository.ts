import { Join } from "java:io.micronaut.data.annotation";
import { MongoAggregateOptions, MongoCollation, MongoFindOptions, MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { provided } from "micronaut";
import type { JavaOptional } from "micronaut";
import { Quantity } from "./Quantity";
import { Sale } from "./Sale";

// tag::options[]
export interface SaleRepository extends CrudRepository<Sale, ObjectId> {
}

@MongoFindOptions({ allowDiskUse: true, maxTimeMS: 1000 })
@MongoAggregateOptions({ allowDiskUse: true, maxTimeMS: 100 })
@MongoCollation("{ locale: 'en_US', numericOrdering: true}")
@MongoRepository
export abstract class SaleRepository {
// end::options[]
    @Join("product")
    @Join("product.manufacturer")
    findById(id: ObjectId): Promise<JavaOptional<Sale>> {
        return provided();
    }

    @Join("product")
    @Join("product.manufacturer")
    findByQuantity(quantity: Quantity): Promise<Sale | null> {
        return provided();
    }
// tag::options[]
}
// end::options[]
