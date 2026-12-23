import { Id, ParameterExpression, Query } from "java:io.micronaut.data.annotation";
import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Page, Pageable, Slice } from "java:io.micronaut.data.model";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { Book } from "./Book";
import { BookDTO } from "./BookDTO";

export interface BookRepository extends CrudRepository<Book, long> {
}

@JdbcRepository({ dialect: Dialect.H2 })
export abstract class BookRepository {
    // tag::simple[]
    abstract findByTitle(title: string): Promise<Book | null>;

    abstract getByTitle(title: string): Promise<Book | null>;

    abstract retrieveByTitle(title: string): Promise<Book | null>;
    // end::simple[]

    // tag::greaterthan[]
    abstract findByPagesGreaterThan(pageCount: int): Promise<Book[]>;
    // end::greaterthan[]

    // tag::logical[]
    abstract findByPagesGreaterThanOrTitleLike(pageCount: int, title: string): Promise<Book[]>;
    // end::logical[]

    // tag::simple-alt[]
    abstract find(title: string): Promise<Book | null>;
    // end::simple-alt[]

    // tag::pageable[]
    abstract findAllByPagesGreaterThan(pageCount: int, pageable: Pageable): Promise<Book[]>;

    abstract findByTitleLike(title: string, pageable: Pageable): Promise<Page<Book>>;

    abstract list(pageable: Pageable): Promise<Slice<Book>>;
    // end::pageable[]

    // tag::simple-projection[]
    abstract findTitleByPagesGreaterThan(pageCount: int): Promise<string[]>;
    // end::simple-projection[]

    // tag::top-projection[]
    abstract findTop3ByTitleLike(title: string): Promise<Book[]>;
    // end::top-projection[]

    // tag::ordering[]
    abstract listOrderByTitle(): Promise<Book[]>;

    abstract listOrderByTitleDesc(): Promise<Book[]>;
    // end::ordering[]

    // tag::explicit[]
    @Query("SELECT * FROM book b WHERE b.title = :t ORDER BY b.title")
    listBooks(t: string): Promise<Book[]> {
        return provided();
    }
    // end::explicit[]

    // tag::inserts[]
    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    @ParameterExpression({ name: "title", expression: "#{book.title + 'ABC'}" })
    @ParameterExpression({ name: "pages", expression: "#{book.pages}" })
    insertCustomExp(book: Book): Promise<void> {
        return provided();
    }

    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    insertOne(book: Book): Promise<void> {
        return provided();
    }

    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    insertMany(books: Book[]): Promise<void> {
        return provided();
    }
    // end::inserts[]

    // tag::save2[]
    abstract persist(title: string, pages: int): Promise<Book>;
    // end::save2[]

    // tag::update[]
    abstract update<S extends Book>(newBook: S): Promise<S>;
    // end::update[]

    // tag::update1[]
    updatePages(@Id id: long, pages: int): Promise<void> {
        return provided();
    }
    // end::update1[]

    // tag::update2[]
    abstract updateByTitle(title: string, pages: int): Promise<void>;
    // end::update2[]

    // tag::updateCustomQuery[]
    @Query("UPDATE book SET title = :title where id = :id")
    updateOne(book: Book): Promise<void> {
        return provided();
    }

    @Query("UPDATE book SET title = :title where id = :id")
    updateMany(books: Book[]): Promise<void> {
        return provided();
    }
    // end::updateCustomQuery[]

    // tag::deleteall[]
    abstract deleteAll(): Promise<void>;
    // end::deleteall[]

    // tag::deleteCustomQuery[]
    @Query("DELETE FROM Book WHERE title = :title")
    deleteOne(book: Book): Promise<void> {
        return provided();
    }

    @Query("DELETE FROM Book WHERE title = :title")
    deleteMany(books: Book[]): Promise<void> {
        return provided();
    }
    // end::deleteCustomQuery[]

    // tag::deleteone[]
    abstract remove(title: string): Promise<void>;
    // end::deleteone[]

    // tag::deleteby[]
    abstract deleteByTitleLike(title: string): Promise<void>;
    // end::deleteby[]

    // tag::dto[]
    abstract findOne(title: string): Promise<BookDTO | null>;
    // end::dto[]
}
