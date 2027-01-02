import { Query } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Page, Pageable, Slice, Sort } from "java:io.micronaut.data.model";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Book } from "./Book";
import { BookSummary } from "./BookSummary";

export interface PagedBookRepository extends CrudRepository<Book, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class PagedBookRepository {
    // tag::explicit[]
    @Query({
        value: "SELECT book_.* FROM book book_ WHERE book_.pages > :pages", // <1>
        countQuery: "SELECT COUNT(*) FROM book book_ WHERE book_.pages > :pages" // <2>
    })
    findLongBooks(pages: int, pageable: Pageable): Promise<Page<Book>> {
        return provided();
    }

    @Query("SELECT book_.* FROM book book_ WHERE book_.pages > :pages") // <3>
    sliceLongBooks(pages: int, pageable: Pageable): Promise<Slice<Book>> {
        return provided();
    }

    @Query("SELECT book_.* FROM book book_ WHERE book_.pages > :pages") // <3>
    listLongBooks(pages: int, pageable: Pageable): Promise<Book[]> {
        return provided();
    }

    @Query("SELECT book_.* FROM book book_ WHERE book_.pages > :pages") // <4>
    listLongBooksSorted(pages: int, sort: Sort): Promise<Book[]> {
        return provided();
    }
    // end::explicit[]

    // tag::native[]
    @Query({
        value: "SELECT * FROM book b WHERE b.title LIKE :title",
        countQuery: "SELECT COUNT(*) FROM book b WHERE b.title LIKE :title",
        nativeQuery: true // <1>
    })
    searchByTitle(title: string, pageable: Pageable): Promise<Page<Book>> {
        return provided();
    }
    // end::native[]

    abstract list(pageable: Pageable): Promise<Page<BookSummary>>;
}
