import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { Sort } from "java:jakarta.data";
import { CursoredPage, Page, PageRequest } from "java:jakarta.data.page";
import { DataRepository, Save } from "java:jakarta.data.repository";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Book } from "./Book";

export interface BookRepository extends DataRepository<Book, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class BookRepository {
    @Save
    saveAll(books: Book[]): Promise<Book[]> {
        return provided();
    }

    abstract findByPagesGreaterThan(pageCount: int, pageRequest: PageRequest): Promise<Book[]>;

    abstract findByTitleLike(title: string, pageRequest: PageRequest): Promise<Page<Book>>;

    abstract list(pageRequest: PageRequest): Promise<Page<Book>>;

    abstract find(pageRequest: PageRequest, sort: Sort<Book>): Promise<CursoredPage<Book>>;

    abstract findByPagesBetween(minPageCount: int, maxPageCount: int, pageRequest: PageRequest): Promise<CursoredPage<Book>>;

    abstract findByTitleStartingWith(title: string, pageRequest: PageRequest): Promise<Page<Book>>;

    abstract deleteAll(): Promise<void>;
}
