package io.micronaut.data.runtime.config

import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import spock.lang.Specification
import spock.lang.Unroll

class DevelopmentSchemaChangesSpec extends Specification {

    void "a new association adds a join table that create mode creates, and leaves the table of its owner unchanged"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)
        def previous = [new RuntimePersistentEntity(DevSchemaShelf)]
        def current = [new RuntimePersistentEntity(DevSchemaShelfWithAuthors), new RuntimePersistentEntity(DevSchemaAuthor)]

        expect: 'the join table is created by the current version only'
        builder.buildCreateTableStatements(current[0], []).count { it.contains('CREATE TABLE') } == 2

        and:
        DevelopmentSchemaChanges.changedTables(previous, current, builder, []).empty
    }

    void "a table that gains a column is reported"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)

        when:
        def changed = DevelopmentSchemaChanges.changedTables(
            [new RuntimePersistentEntity(DevSchemaShelfWithAuthors), new RuntimePersistentEntity(DevSchemaLowerBook)],
            [new RuntimePersistentEntity(DevSchemaShelfWithAuthors), new RuntimePersistentEntity(DevSchemaUpperBook)],
            builder, [])

        then: 'on H2 the quoted names book and BOOK are two tables'
        changed.empty

        when:
        changed = DevelopmentSchemaChanges.changedTables(
            [new RuntimePersistentEntity(DevSchemaLowerBook)],
            [new RuntimePersistentEntity(DevSchemaUpperBook)],
            new SqlQueryBuilder(Dialect.ORACLE), [])

        then: 'on Oracle both are the table BOOK, which gained a column'
        changed == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaUpperBook.name, 'BOOK')]
    }

    void "a table whose name changes only in a way the database does not see is unchanged"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.ORACLE)
        def previous = new RuntimePersistentEntity(DevSchemaUnquotedLowerBook)
        def current = new RuntimePersistentEntity(DevSchemaUnquotedUpperBook)

        expect: 'the statements differ in the name only'
        builder.buildCreateTableStatements(previous, []) != builder.buildCreateTableStatements(current, [])

        and: 'on Oracle the unquoted names book and BOOK are the table BOOK'
        DevelopmentSchemaChanges.changedTables([previous], [current], builder, []).empty
    }

    void "the table of an entity is compared over a join table of the same name"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)
        def shelf = new RuntimePersistentEntity(DevSchemaShelfWithAuthors)
        def author = new RuntimePersistentEntity(DevSchemaAuthor)

        when: 'the join table comes first, and the entity of the same name gains a column'
        def changed = DevelopmentSchemaChanges.changedTables(
            [shelf, author, new RuntimePersistentEntity(DevSchemaShelfAuthor)],
            [shelf, author, new RuntimePersistentEntity(DevSchemaShelfAuthorWithRank)],
            builder, [])

        then:
        changed == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaShelfAuthorWithRank.name, 'shelf_author')]
    }

    @Unroll
    void "the table #name on #dialect is #key"(Dialect dialect, String name, List<String> key) {
        expect:
        DevelopmentSchemaChanges.tableKey(name, dialect) == key

        where:
        dialect            | name                    | key
        Dialect.ORACLE     | 'book'                  | ['BOOK']
        Dialect.ORACLE     | '"BOOK"'                | ['BOOK']
        Dialect.ORACLE     | '"book"'                | ['book']
        Dialect.H2         | '`book`'                | ['book']
        Dialect.H2         | 'book'                  | ['BOOK']
        Dialect.POSTGRES   | 'book'                  | ['book']
        Dialect.POSTGRES   | '"book"'                | ['book']
        Dialect.POSTGRES   | '"Book"'                | ['Book']
        Dialect.POSTGRES   | '"app"."book"'          | ['app', 'book']
        Dialect.POSTGRES   | '"app.book"'            | ['app.book']
        Dialect.POSTGRES   | '"${schema.name}".book' | ['${schema.name}', 'book']
        Dialect.MYSQL      | '`Book`'                | ['Book']
        Dialect.MYSQL      | 'book'                  | ['book']
        Dialect.SQL_SERVER | '[dbo].[Book]'          | ['dbo', 'Book']
        Dialect.SQLITE     | '"Book"'                | ['book']
        Dialect.SQLITE     | 'BOOK'                  | ['book']
    }
}
