import { Controller, Delete, Get, Post } from "java:io.micronaut.http.annotation";
import type { int, long } from "micronaut";
import { Book } from "./Book";
import { BookDto } from "./BookDto";
import { BookRepository } from "./BookRepository";

@Controller("/books")
export class BookController {
    constructor(private readonly bookRepository: BookRepository) {
    }

    @Post
    async save(title: string, pages: int): Promise<BookDto> {
        return toDto(await this.bookRepository.save(new Book(title, pages)));
    }

    @Get("/{id}")
    async findOne(id: long): Promise<BookDto | null> {
        const book = (await this.bookRepository.findById(id)).orElse(null);
        return book && toDto(book);
    }

    @Get
    async findAll(): Promise<BookDto[]> {
        return [...await this.bookRepository.findAll()].map(toDto);
    }

    @Get("/withoutTenancy")
    async findAllWithoutTenancy(): Promise<BookDto[]> {
        return [...await this.bookRepository.findAll$WithoutTenancy()].map(toDto);
    }

    @Delete
    async deleteAll(): Promise<void> {
        await this.bookRepository.deleteAll();
    }
}

function toDto(book: Book): BookDto {
    return new BookDto(String(book.id), book.title, book.pages);
}
