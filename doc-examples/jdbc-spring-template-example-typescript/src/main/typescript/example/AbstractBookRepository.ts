import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { DelegatingDataSource } from "java:io.micronaut.data.connection.jdbc.advice";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Transactional } from "java:jakarta.transaction";
import { DataSource } from "java:javax.sql";
import { JdbcTemplate } from "java:org.springframework.jdbc.core";
import type { long } from "micronaut";
import { Book } from "./Book";

// tag::clazz[]
export interface AbstractBookRepository extends CrudRepository<Book, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class AbstractBookRepository {
    private readonly jdbcTemplate: JdbcTemplate;

    constructor(dataSource: DataSource) { // <1>
        this.jdbcTemplate = new JdbcTemplate(DelegatingDataSource.unwrapDataSource(dataSource)); // <2>
    }

    @Transactional
    findByTitle(title: string): Book[] {
        const rows = this.jdbcTemplate.queryForList("SELECT * FROM Book AS book WHERE book.title = ?", title); // <3>
        return [...rows].map(row => new Book(row.get("id"), row.get("title"), row.get("pages")));
    }
}
// end::clazz[]
