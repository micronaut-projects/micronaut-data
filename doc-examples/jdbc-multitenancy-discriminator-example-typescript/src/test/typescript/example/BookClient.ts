import { Delete, Get, Post } from "java:io.micronaut.http.annotation";
import { provided } from "micronaut";
import type { int } from "micronaut";
import { BookDto } from "./BookDto";

export abstract class BookClient {
    @Post
    save(title: string, pages: int): Promise<BookDto> {
        return provided();
    }

    @Get("/{id}")
    findOne(id: string): Promise<BookDto | null> {
        return provided();
    }

    @Get
    findAll(): Promise<BookDto[]> {
        return provided();
    }

    @Get("/withoutTenancy")
    findAllWithoutTenancy(): Promise<BookDto[]> {
        return provided();
    }

    @Delete
    deleteAll(): Promise<void> {
        return provided();
    }
}
