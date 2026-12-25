import { Id, Version } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { Student } from "./Student";

// tag::studentRepository[]
export interface StudentRepository extends CrudRepository<Student, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class StudentRepository {
    updateName(@Id id: long, @Version version: long, name: string): Promise<void> {
        return provided();
    }

    remove(@Id id: long, @Version version: long): Promise<void> {
        return provided();
    }
}
// end::studentRepository[]
