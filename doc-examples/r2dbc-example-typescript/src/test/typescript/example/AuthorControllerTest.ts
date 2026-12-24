import { HttpClient } from "java:io.micronaut.http.client";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { Author } from "./Author";
import { AuthorRepository } from "./AuthorRepository";

@MicronautTest({ transactional: false })
export class AuthorControllerTest {
    @Inject @Client("/authors") client!: HttpClient;

    @Inject authorRepository!: AuthorRepository;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.authorRepository.deleteAll();
    }

    @Test
    async testAuthors(): Promise<void> {
        const king = (await this.authorRepository.save(new Author("Stephen King")))!;
        await this.authorRepository.save(new Author("James Patterson"));

        const authors: Author[] = JSON.parse((await this.client.retrieve("/"))!);
        Assertions.assertEquals("James Patterson,Stephen King", authors.map(author => author.name).sort().join());

        const author: Author = JSON.parse((await this.client.retrieve(`/${king.id}`))!);
        Assertions.assertEquals("Stephen King", author.name);
    }
}
