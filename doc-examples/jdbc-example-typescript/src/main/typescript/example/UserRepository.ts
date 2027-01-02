import { Query } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { long } from "micronaut";
import { User } from "./User";

export interface UserRepository extends CrudRepository<User, long> { // <1>
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class UserRepository {
    @Query("UPDATE users SET userEnabled = false WHERE id = :id") // <2>
    deleteById(id: long): Promise<void> {
        return provided();
    }

    @Query("SELECT * FROM users WHERE userEnabled = false") // <3>
    findDisabled(): Promise<User[]> {
        return provided();
    }
}
