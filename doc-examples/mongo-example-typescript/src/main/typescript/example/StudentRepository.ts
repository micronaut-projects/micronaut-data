import { Id, Version } from "java:io.micronaut.data.annotation";
import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Student } from "./Student";

// tag::studentRepository[]
export interface StudentRepository extends CrudRepository<Student, ObjectId> {
}

@MongoRepository
export abstract class StudentRepository {
    updateName(@Id id: ObjectId, @Version version: long, name: string): Promise<void> {
        return provided();
    }

    remove(@Id id: ObjectId, @Version version: long): Promise<void> {
        return provided();
    }
}
// end::studentRepository[]
