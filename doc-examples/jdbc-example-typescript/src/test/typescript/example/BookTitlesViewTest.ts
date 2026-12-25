import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { SchemaGenerate } from "java:io.micronaut.data.runtime.config";
import { SchemaContext } from "java:io.micronaut.data.runtime.schema";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { TransactionOperations } from "java:io.micronaut.transaction";
import { Inject } from "java:jakarta.inject";
import { Connection } from "java:java.sql";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";
import { BookTitlesViewContributor } from "./BookTitlesViewContributor";

@MicronautTest({ transactional: false })
export class BookTitlesViewTest {
    @Inject bookRepository!: BookRepository;

    @Inject transactionOperations!: TransactionOperations<Connection>;

    @Inject contributor!: BookTitlesViewContributor;

    @Test
    async theContributedViewIsCreatedOverTheBookTable(): Promise<void> {
        const book = await this.bookRepository.save(new Book("The Left Hand of Darkness", 300));
        const found = await this.transactionOperations.executeRead(status => {
            const ps = status.getConnection().prepareStatement("SELECT title FROM book_titles WHERE id = ?");
            try {
                ps.setLong(1, book.id!);
                const rs = ps.executeQuery();
                return rs.next() ? rs.getString(1) : null;
            } finally {
                ps.close();
            }
        });
        Assertions.assertEquals("The Left Hand of Darkness", found);
        await this.bookRepository.deleteAll();
    }

    @Test
    theContributorDoesNotApplyToADataSourceWithoutTheBookEntity(): void {
        const other = new SchemaContext("other", Dialect.H2, null, SchemaGenerate.CREATE_DROP, []);
        Assertions.assertEquals(0, this.contributor.buildCreateStatements(other, []).length);
        Assertions.assertEquals(0, this.contributor.buildDropStatements(other, []).length);
    }
}
