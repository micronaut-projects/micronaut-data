// tag::repository[]
import { Id, Join, ParameterExpression, Query } from "java:io.micronaut.data.annotation";
import { Procedure } from "java:io.micronaut.data.annotation.sql";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { CursoredPage, CursoredPageable, Page, Pageable, Slice } from "java:io.micronaut.data.model";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Book } from "./Book";
import { BookDTO } from "./BookDTO";

export interface BookRepository extends CrudRepository<Book, long> { // <2>
}

@JdbcRepository({ dialect: Dialect.H2 }) // <1>
export abstract class BookRepository {
    abstract find(title: string): Promise<Book | null>;
// end::repository[]

    abstract list(pageable: Pageable): Promise<Slice<Book>>;

    abstract findByPagesGreaterThan(pageCount: int, pageable: Pageable): Promise<Book[]>;

    abstract findByTitleLike(title: string, pageable: Pageable): Promise<Page<Book>>;

    // tag::cursored-pageable[]
    abstract query(pageable: CursoredPageable): Promise<CursoredPage<Book>>; // <1>

    abstract findByPagesBetween(minPageCount: int, maxPageCount: int, pageable: Pageable): Promise<CursoredPage<Book>>; // <2>

    abstract findByTitleStartingWith(title: string, pageable: Pageable): Promise<Page<Book>>; // <3>
    // end::cursored-pageable[]

    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    @ParameterExpression({ name: "title", expression: "#{book.title + 'ABC'}" })
    @ParameterExpression({ name: "pages", expression: "#{book.pages}" })
    insertCustomExp(book: Book): Promise<void> {
        return provided();
    }

    // tag::update[]
    updatePages(@Id id: long, pages: int): Promise<void> {
        return provided();
    }

    updateTitle(@Id id: long, title: string): Promise<void> {
        return provided();
    }
    // end::update[]

    abstract findOne(title: string): Promise<BookDTO | null>;

    // tag::native[]
    @Query("select * from book b where b.title like :title limit 5")
    findBooks(title: string): Promise<Book[]> {
        return provided();
    }
    // end::native[]

    // tag::procedure[]
    @Procedure
    calculateSum(bookId: long): Promise<long> {
        return provided();
    }
    // end::procedure[]

    // tag::onetomanycustom[]
    @Query(`
        SELECT book_.*,
               reviews_.id AS reviews_id, reviews_.reviewer AS reviews_reviewer,
               reviews_.content AS reviews_content
        FROM book book_ INNER JOIN book_review book_review_ ON book_.id = book_review_.book_id
                        INNER JOIN review reviews_ ON book_review_.review_id = reviews_.id
        WHERE book_.title = :title
        `)
    @Join("reviews")
    searchBooksByTitle(title: string): Promise<Book[]> {
        return provided();
    }
    // end::onetomanycustom[]
// tag::repository[]
}
// end::repository[]
