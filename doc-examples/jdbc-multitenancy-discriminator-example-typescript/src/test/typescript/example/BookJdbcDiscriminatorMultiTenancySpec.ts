import { Header } from "java:io.micronaut.http.annotation";
import { Client } from "java:io.micronaut.http.client.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { AfterEach, Assertions, Test } from "java:org.junit.jupiter.api";
import { BookClient } from "./BookClient";

// tag::clients[]
@Header({ name: "tenantId", value: "foo" })
@Client("/books")
export abstract class FooBookClient extends BookClient {
}

@Header({ name: "tenantId", value: "bar" })
@Client("/books")
export abstract class BarBookClient extends BookClient {
}
// end::clients[]

@MicronautTest({ transactional: false })
export class BookJdbcDiscriminatorMultiTenancySpec {
    @Inject fooBookClient!: FooBookClient;
    @Inject barBookClient!: BarBookClient;

    @AfterEach
    async cleanup(): Promise<void> {
        await this.fooBookClient.deleteAll();
        await this.barBookClient.deleteAll();
    }

    @Test
    async testRest(): Promise<void> {
        const saved = await this.fooBookClient.save("The Stand", 1000);
        Assertions.assertNotNull(saved.id);
        Assertions.assertEquals("The Stand", (await this.fooBookClient.findOne(saved.id))!.title);

        // the book is of the tenant foo alone
        Assertions.assertEquals(1, (await this.fooBookClient.findAll()).length);
        Assertions.assertEquals(0, (await this.barBookClient.findAll()).length);

        // a method without the tenant returns all books
        Assertions.assertEquals(1, (await this.barBookClient.findAllWithoutTenancy()).length);
        Assertions.assertEquals(1, (await this.fooBookClient.findAllWithoutTenancy()).length);

        // each tenant deletes its own books
        await this.barBookClient.deleteAll();
        Assertions.assertEquals(1, (await this.fooBookClient.findAll()).length);
        await this.fooBookClient.deleteAll();
        Assertions.assertEquals(0, (await this.fooBookClient.findAll()).length);
    }
}
