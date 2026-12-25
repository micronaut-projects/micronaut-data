import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { JdbcOperations } from "java:io.micronaut.data.jdbc.runtime";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Transactional } from "java:jakarta.transaction";
import type { long } from "micronaut";
import { Book } from "./Book";

export interface AbstractBookRepository extends CrudRepository<Book, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class AbstractBookRepository {
    constructor(protected readonly jdbcOperations: JdbcOperations) {
    }

    @Transactional
    findByTitle(title: string): Book[] {
        const sql = "SELECT * FROM Book AS book WHERE book.title = ?";
        return this.jdbcOperations.prepareStatement(sql, statement => {
            statement.setString(1, title);
            const resultSet = statement.executeQuery();
            return [...this.jdbcOperations.entityStream(resultSet, Book).toList()];
        });
    }
}
