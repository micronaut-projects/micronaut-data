package io.micronaut.data.runtime.config

import io.micronaut.context.BeanContext
import io.micronaut.context.ApplicationContext
import io.micronaut.context.env.DefaultPropertyPlaceholderResolver
import io.micronaut.context.env.PropertySource
import io.micronaut.context.env.PropertySourcePropertyResolver
import io.micronaut.context.env.PropertyPlaceholderResolver
import io.micronaut.context.reload.ClassChange
import io.micronaut.context.reload.ClassChangeEvent
import io.micronaut.context.reload.ReloadStrategy
import io.micronaut.core.convert.ConversionService
import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.runtime.schema.SchemaContext
import io.micronaut.data.runtime.schema.SchemaContributor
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
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder)).empty
    }

    void "a table that gains a column is reported"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)

        when:
        def changed = DevelopmentSchemaChanges.changedTables(
            [new RuntimePersistentEntity(DevSchemaShelfWithAuthors), new RuntimePersistentEntity(DevSchemaLowerBook)],
            [new RuntimePersistentEntity(DevSchemaShelfWithAuthors), new RuntimePersistentEntity(DevSchemaUpperBook)],
            schema(builder))

        then: 'on H2, which converts backtick quoted names like unquoted ones, book and BOOK are the table BOOK'
        changed == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaUpperBook.name, 'BOOK')]

        when:
        changed = DevelopmentSchemaChanges.changedTables(
            [new RuntimePersistentEntity(DevSchemaLowerBook)],
            [new RuntimePersistentEntity(DevSchemaUpperBook)],
            schema(new SqlQueryBuilder(Dialect.ORACLE)))

        then: 'on Oracle both are the table BOOK, which gained a column'
        changed == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaUpperBook.name, 'BOOK')]

        when:
        changed = DevelopmentSchemaChanges.changedTables(
            [new RuntimePersistentEntity(DevSchemaLowerBook)],
            [new RuntimePersistentEntity(DevSchemaUpperBook)],
            schema(new SqlQueryBuilder(Dialect.POSTGRES)))

        then: 'on PostgreSQL the quoted names book and BOOK are two tables'
        changed.empty
    }

    void "a table whose name changes only in a way the database does not see is unchanged"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.ORACLE)
        def previous = new RuntimePersistentEntity(DevSchemaUnquotedLowerBook)
        def current = new RuntimePersistentEntity(DevSchemaUnquotedUpperBook)

        expect: 'the statements differ in the name only'
        builder.buildCreateTableStatements(previous, []) != builder.buildCreateTableStatements(current, [])

        and: 'on Oracle the unquoted names book and BOOK are the table BOOK'
        DevelopmentSchemaChanges.changedTables([previous], [current], schema(builder)).empty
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
            schema(builder))

        then:
        changed == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaShelfAuthorWithRank.name, 'SHELF_AUTHOR')]
    }

    void "a table named by a property placeholder is the table the placeholder resolves to"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.POSTGRES)
        def previous = new RuntimePersistentEntity(DevSchemaPlaceholderBook)
        def current = new RuntimePersistentEntity(DevSchemaLowerBookWithPages)

        when: 'the placeholder that resolves to book is replaced by book, and the entity gains a column'
        def changed = DevelopmentSchemaChanges.changedTables([previous], [current], schema(builder, [], placeholders('app.table': 'book')))

        then:
        changed == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'book')]

        when: 'the placeholder resolves to another table'
        changed = DevelopmentSchemaChanges.changedTables([previous], [current], schema(builder, [], placeholders('app.table': 'volume')))

        then:
        changed.empty

        when: 'on Oracle, which keeps the case of the quoted name the placeholder resolves to, the literal book is BOOK'
        changed = DevelopmentSchemaChanges.changedTables([previous], [current],
            schema(new SqlQueryBuilder(Dialect.ORACLE), [], placeholders('app.table': 'book')))

        then:
        new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(current, [])[0].contains('"BOOK"')
        changed.empty
    }

    void "the entities a schema contributor selects are left to it"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)
        def previous = [new RuntimePersistentEntity(DevSchemaLowerBook)]
        def current = [new RuntimePersistentEntity(DevSchemaLowerBookWithPages)]
        SchemaContributor books = new SchemaContributor() {
            @Override
            List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
                entities.findAll { it.persistedName == 'book' }
            }
        }
        SchemaContributor none = new SchemaContributor() {
            @Override
            List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
                []
            }
        }

        expect: 'a table the schema generator builds is compared'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [none])) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK')]

        and: 'a table a contributor builds is not'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [none, books])).empty
    }

    void "a changed table that a changed schema contributor built is reported with the contributor, if it is edited"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)
        def previous = [new RuntimePersistentEntity(DevSchemaLowerBook)]
        def current = [new RuntimePersistentEntity(DevSchemaLowerBookWithPages)]
        SchemaContributor books = new SchemaContributor() {
            @Override
            List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
                entities.findAll { it.persistedName == 'book' }
            }
        }
        Map<String, String> builtByBooks = [(DevSchemaLowerBook.name): books.getClass().name]

        expect: 'a contributor that carries over keeps the table'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books]),
            { DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER }).empty

        and: 'an edited contributor that built the table is compared as an ordinary table, and named, since it may still build it'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books], null, builtByBooks),
            { DevelopmentSchemaChanges.ContributorFate.CHANGED }) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK', books.getClass().name)]

        and: 'an edited contributor that did not build the table is not named'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books]),
            { DevelopmentSchemaChanges.ContributorFate.CHANGED }) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK')]

        and: 'a removed contributor builds nothing'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books], null, builtByBooks),
            { DevelopmentSchemaChanges.ContributorFate.REMOVED }) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK')]
    }

    void "an entity that a schema contributor no longer selects is compared with its previous version"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)
        SchemaContributor previousBooks = new SchemaContributor() {
            @Override
            List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
                entities.findAll { it.name == DevSchemaLowerBook.name }
            }
        }

        expect: 'the table the contributor created is kept by create mode, which the entity now relies on'
        DevelopmentSchemaChanges.changedTables(
            [new RuntimePersistentEntity(DevSchemaLowerBook)],
            [new RuntimePersistentEntity(DevSchemaLowerBookWithPages)],
            schema(builder, [previousBooks])) == [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK')]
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
        Dialect.H2         | '`book`'                | ['BOOK']
        Dialect.H2         | '`BOOK`'                | ['BOOK']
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

    void "the entities of two generations are read with the loader of each, from the packages of the data source"() {
        given:
        def builder = new SqlQueryBuilder(Dialect.H2)
        ClassLoader running = getClass().classLoader
        ClassLoader next = new URLClassLoader(new URL[0], running)
        def books = new BooksContributor()
        def change = new ClassChangeEvent(this, Set.of(running), next,
            [new ClassChange(BooksContributor.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RESTART)
        def packages = [DevelopmentSchemaChanges.package.name]

        expect: 'the same generation has no changes'
        DevelopmentSchemaChanges.changedTables(new ClassChangeEvent(this, Set.of(), running, [], ReloadStrategy.RESTART),
            running, packages, schema(builder)).empty

        and: 'generations with the same entities have none, whichever contributors changed'
        DevelopmentSchemaChanges.changedTables(change, running, packages, schema(builder, [books], null,
            [(DevSchemaLowerBook.name): BooksContributor.name])).empty

        and: 'nor do generations with no entity in the packages'
        DevelopmentSchemaChanges.changedTables(change, running, ['io.example.none'], schema(builder)).empty
    }

    void "a contributor carries over unless it is an instance of the running generation that the change set affects"() {
        given:
        ClassLoader running = getClass().classLoader
        def contributor = new BooksContributor()
        def affecting = { String className, ClassLoader next, Set<ClassLoader> retired ->
            new ClassChangeEvent(this, retired, next, [new ClassChange(className, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD)
        }
        ClassLoader next = new URLClassLoader(new URL[0], running)
        ClassLoader withoutTests = new URLClassLoader(new URL[0], ClassLoader.platformClassLoader)

        expect: 'a change set without its types leaves it'
        DevelopmentSchemaChanges.fate(contributor, affecting('io.example.Other', next, Set.of(running))) ==
            DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER

        and: 'an instance of the new generation selects as the new generation does'
        DevelopmentSchemaChanges.fate(contributor, affecting(BooksContributor.name, next, Set.of())) ==
            DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER

        and: 'its class, an interface it implements or the class enclosing it changes it, while the new generation has its class'
        [BooksContributor.name, SchemaContributor.name, DevelopmentSchemaChangesSpec.name].every {
            DevelopmentSchemaChanges.fate(contributor, affecting(it, next, Set.of(running))) == DevelopmentSchemaChanges.ContributorFate.CHANGED
        }

        and: 'a new generation without its class removes it'
        DevelopmentSchemaChanges.fate(contributor, affecting(BooksContributor.name, withoutTests, Set.of(running))) ==
            DevelopmentSchemaChanges.ContributorFate.REMOVED
    }

    void "the schema is generated again only by a context that recreates its generator"() {
        given:
        BeanContext plain = Mock()
        def context = ApplicationContext.run()
        def generator = new Generator()
        context.registerSingleton(Generator, generator)

        when: 'a context that does not track dependencies keeps the schema'
        DevelopmentSchemaChanges.regenerate(plain, Generator)

        then:
        0 * plain._

        when: 'a context without a dependency graph cannot recreate the generator, which it keeps'
        DevelopmentSchemaChanges.regenerate(context, Generator)

        then:
        context.getBean(Generator).is(generator)

        when: 'a generator that does not exist is not created'
        DevelopmentSchemaChanges.regenerate(context, BooksContributor)

        then:
        !context.findBean(BooksContributor).present

        cleanup:
        context.close()
    }

    void "an unquoted name of any length is read"() {
        given:
        String name = 'b' * 100_000

        expect:
        DevelopmentSchemaChanges.tableKey(name, Dialect.H2) == [name.toUpperCase()]
    }

    static class Generator {
    }

    static class BooksContributor implements SchemaContributor {
        @Override
        List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
            entities.findAll { it.persistedName == 'book' }
        }
    }

    private static DevelopmentSchemaChanges.DataSourceSchema schema(SqlQueryBuilder builder,
                                                                    List<SchemaContributor> contributors = [],
                                                                    PropertyPlaceholderResolver placeholderResolver = null,
                                                                    Map<String, String> entityContributors = [:]) {
        new DevelopmentSchemaChanges.DataSourceSchema('default', builder, null, [], contributors, placeholderResolver, entityContributors)
    }

    private static PropertyPlaceholderResolver placeholders(Map<String, Object> properties) {
        new DefaultPropertyPlaceholderResolver(new PropertySourcePropertyResolver(PropertySource.of(properties)), ConversionService.SHARED)
    }
}
