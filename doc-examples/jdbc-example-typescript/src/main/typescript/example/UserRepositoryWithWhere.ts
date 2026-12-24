import { Where } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { provided } from "micronaut";
import { User } from "./User";

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class UserRepositoryWithWhere {
    @Where("@.userEnabled = false")
    findAll(): Promise<User[]> {
        return provided();
    }
}
