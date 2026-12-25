import { JdbcSchemaContributor } from "java:io.micronaut.data.jdbc.config";
import { PersistentEntity } from "java:io.micronaut.data.model";
import { SchemaContext } from "java:io.micronaut.data.runtime.schema";
import { Singleton } from "java:jakarta.inject";

// tag::contributor[]
@Singleton
export class BookTitlesViewContributor implements JdbcSchemaContributor.Required { // <1>
    buildCreateStatements(context: SchemaContext, entities: PersistentEntity[]): string[] {
        if (!this.hasBookTable(context)) { // <2>
            return [];
        }
        return ["CREATE VIEW book_titles AS SELECT id, title FROM book"]; // <3>
    }

    buildDropStatements(context: SchemaContext, entities: PersistentEntity[]): string[] {
        if (!this.hasBookTable(context)) {
            return [];
        }
        return ["DROP VIEW IF EXISTS book_titles"]; // <4>
    }

    private hasBookTable(context: SchemaContext): boolean {
        return [...context.entities()].some(entity => entity.getSimpleName() === "Book");
    }
}
// end::contributor[]
