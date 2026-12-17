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
import io.micronaut.context.annotation.Factory
import jakarta.inject.Singleton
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

    void "a changed table is reported with the contributors whose selection the new generation does not know"() {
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
        }

        expect: 'a contributor that carries over keeps the table'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books]),
            { DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER }, Map.of()).empty

        and: 'an edited contributor is compared as an ordinary table, and named, since it may still build it'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books]),
            { DevelopmentSchemaChanges.ContributorFate.CHANGED }, Map.of()) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK', [books.getClass().name])]

        and: 'a removed contributor builds nothing'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [books]),
            { DevelopmentSchemaChanges.ContributorFate.REMOVED }, Map.of()) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK')]

        and: 'an added contributor may take over a table the schema generator built'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder),
            { DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER }, Map.of('example.BookSchema', 'example.BookSchema')) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK', ['example.BookSchema'])]

        and: 'an added contributor the context already has an instance of selects as the new generation does'
        DevelopmentSchemaChanges.changedTables(previous, current, schema(builder, [none]),
            { DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER }, Map.of(none.getClass().name, none.getClass().name)) ==
            [new DevelopmentSchemaChanges.ChangedTable(DevSchemaLowerBookWithPages.name, 'BOOK')]
    }

    void "the schema contributor classes a change set adds or changes are the beans of the new generation"() {
        given:
        ClassLoader next = new URLClassLoader(new URL[0], getClass().classLoader)
        def change = new ClassChangeEvent(this, Set.of(), next, [
            new ClassChange(BeanContributor.name, ClassChange.Kind.ADDED),
            new ClassChange(BooksContributor.name, ClassChange.Kind.MODIFIED),
            new ClassChange(DevSchemaLowerBook.name, ClassChange.Kind.ADDED),
            new ClassChange('io.example.Missing', ClassChange.Kind.ADDED),
            new ClassChange(Generator.name, ClassChange.Kind.REMOVED)
        ], ReloadStrategy.RESTART)

        expect: 'a bean, not a class without a bean definition'
        DevelopmentSchemaChanges.newContributors(change, SchemaContributor).changed().values() as Set == [BeanContributor.name] as Set

        and: 'only the contributors of the type the schema generator is given'
        DevelopmentSchemaChanges.newContributors(change, OtherDriverContributor).all().empty

        and: 'a factory product, by its factory'
        DevelopmentSchemaChanges.newContributors(new ClassChangeEvent(this, Set.of(), next,
            [new ClassChange(ContributorFactory.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RESTART), SchemaContributor).changed().values() as List ==
            [ContributorFactory.name, ContributorFactory.name]

        and: 'no contributor when the change set has none'
        DevelopmentSchemaChanges.newContributors(new ClassChangeEvent(this, Set.of(), next,
            [new ClassChange(DevSchemaLowerBook.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RESTART), SchemaContributor).changed().isEmpty()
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
        def recording = new RecordingContributor()

        expect: 'the same generation has no changes'
        DevelopmentSchemaChanges.changedTables(new ClassChangeEvent(this, Set.of(), running, [], ReloadStrategy.RESTART),
            running, packages, schema(builder)).empty

        and: 'generations with the same entities have none, whichever contributors changed'
        DevelopmentSchemaChanges.changedTables(change, running, packages, schema(builder, [books, recording])).empty

        and: 'the entities of the packages are read'
        recording.seen.contains(DevSchemaLowerBook.name)

        when:
        recording.seen.clear()

        then: 'those of other packages are not'
        DevelopmentSchemaChanges.changedTables(change, running, ['io.example.none'], schema(builder, [recording])).empty
        recording.seen.empty
    }

    void "a contributor carries over unless it is an instance of the running generation that the change set affects"() {
        given:
        ClassLoader running = getClass().classLoader
        def contributor = new BooksContributor()
        def affecting = { String className, ClassLoader newLoader, Set<ClassLoader> retired ->
            new ClassChangeEvent(this, retired, newLoader, [new ClassChange(className, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD)
        }
        ClassLoader next = new URLClassLoader(new URL[0], running)
        ClassLoader withoutTests = new URLClassLoader(new URL[0], ClassLoader.platformClassLoader)
        def definitions = ApplicationContext.run()
        String productIdentity = DevelopmentSchemaChanges.identity(new FactoryContributor(), definitions.getBeanDefinition(FactoryContributor))

        expect: 'a change set without its types leaves it'
        DevelopmentSchemaChanges.fate(contributor, affecting('io.example.Other', next, Set.of(running)), null, Set.of()) ==
            DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER

        and: 'an instance of the new generation selects as the new generation does'
        DevelopmentSchemaChanges.fate(contributor, affecting(BooksContributor.name, next, Set.of()), null, Set.of()) ==
            DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER

        and: 'its class, an interface it implements or the class enclosing it changes it, while the new generation has its class'
        [BooksContributor.name, SchemaContributor.name, DevelopmentSchemaChangesSpec.name].every {
            DevelopmentSchemaChanges.fate(contributor, affecting(it, next, Set.of(running)), null, Set.of()) == DevelopmentSchemaChanges.ContributorFate.CHANGED
        }

        and: 'a changed factory changes its product, whose class does not change, and no other contributor'
        DevelopmentSchemaChanges.fate(new FactoryContributor(), affecting(ContributorFactory.name, next, Set.of(running)),
            definitions.getBeanDefinition(FactoryContributor), [productIdentity] as Set) == DevelopmentSchemaChanges.ContributorFate.CHANGED
        DevelopmentSchemaChanges.fate(contributor, affecting(ContributorFactory.name, next, Set.of(running)),
            definitions.getBeanDefinition(BeanContributor), [productIdentity] as Set) == DevelopmentSchemaChanges.ContributorFate.CARRIES_OVER

        and: 'a factory product of a class the generations share is stale with its definition'
        DevelopmentSchemaChanges.fate(new SchemaContributor() {}, affecting(ContributorFactory.name, next, Set.of(running)),
            definitions.getBeanDefinition(FactoryContributor), [productIdentity] as Set) == DevelopmentSchemaChanges.ContributorFate.CHANGED

        and: 'a factory the new generation no longer has removes its product, whose class it keeps'
        DevelopmentSchemaChanges.fate(new FactoryContributor(), affecting(ContributorFactory.name, next, Set.of(running)),
            definitions.getBeanDefinition(FactoryContributor), Set.of()) == DevelopmentSchemaChanges.ContributorFate.REMOVED

        and: 'a factory product is named by its factory, and matched by the definition of its method'
        DevelopmentSchemaChanges.name(new FactoryContributor(), definitions.getBeanDefinition(FactoryContributor)) == ContributorFactory.name
        DevelopmentSchemaChanges.name(contributor, definitions.getBeanDefinition(BeanContributor)) == BeanContributor.name
        DevelopmentSchemaChanges.name(contributor, null) == BooksContributor.name
        productIdentity != DevelopmentSchemaChanges.identity(new OtherFactoryContributor(), definitions.getBeanDefinition(OtherFactoryContributor))
        DevelopmentSchemaChanges.identity(contributor, null) == BooksContributor.name

        and: 'a new generation without its class removes it'
        DevelopmentSchemaChanges.fate(contributor, affecting(BooksContributor.name, withoutTests, Set.of(running)), null, Set.of()) ==
            DevelopmentSchemaChanges.ContributorFate.REMOVED

        cleanup:
        definitions.close()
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

    void "a table name qualified with any number of parts is read"() {
        given:
        String name = 'a.' * 50_000 + 'book'
        def matcher = DevelopmentSchemaChanges.CREATE_TABLE_NAME.matcher("CREATE TABLE ${name} (id INT)")

        expect:
        matcher.find()
        matcher.group(1) == name
    }

    void "an unquoted name of any length is read"() {
        given:
        String name = 'b' * 100_000

        expect:
        DevelopmentSchemaChanges.tableKey(name, Dialect.H2) == [name.toUpperCase()]
    }

    static class Generator {
    }

    /**
     * A schema contributor bean, which the new generation of a change set that adds it may be given.
     */
    @Singleton
    static class BeanContributor implements SchemaContributor {
    }

    /**
     * Produces a schema contributor.
     */
    @Factory
    static class ContributorFactory {
        @Singleton
        FactoryContributor contributor() {
            new FactoryContributor()
        }

        @Singleton
        OtherFactoryContributor otherContributor() {
            new OtherFactoryContributor()
        }
    }

    /**
     * The other schema contributor that the factory produces.
     */
    static class OtherFactoryContributor implements SchemaContributor {
    }

    /**
     * A schema contributor that a factory produces.
     */
    static class FactoryContributor implements SchemaContributor {
    }

    /**
     * The contributors of a driver other than that of {@link BooksContributor}.
     */
    static interface OtherDriverContributor extends SchemaContributor {
    }

    /**
     * Selects nothing, and records the entities it is asked to select from.
     */
    static class RecordingContributor implements SchemaContributor {
        final Set<String> seen = []

        @Override
        List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
            seen.addAll(entities*.name)
            []
        }
    }

    static class BooksContributor implements SchemaContributor {
        @Override
        List<PersistentEntity> selectEntities(SchemaContext context, List<PersistentEntity> entities) {
            entities.findAll { it.persistedName == 'book' }
        }
    }

    private static DevelopmentSchemaChanges.DataSourceSchema schema(SqlQueryBuilder builder,
                                                                    List<SchemaContributor> contributors = [],
                                                                    PropertyPlaceholderResolver placeholderResolver = null) {
        new DevelopmentSchemaChanges.DataSourceSchema('default', builder, null, [], contributors, placeholderResolver, SchemaContributor, { null })
    }

    private static PropertyPlaceholderResolver placeholders(Map<String, Object> properties) {
        new DefaultPropertyPlaceholderResolver(new PropertySourcePropertyResolver(PropertySource.of(properties)), ConversionService.SHARED)
    }
}
