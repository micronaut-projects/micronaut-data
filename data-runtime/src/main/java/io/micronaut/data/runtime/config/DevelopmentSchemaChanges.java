/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.data.runtime.config;

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.env.PropertyPlaceholderResolver;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.io.service.SoftServiceLoader;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.IdentifierNamingStrategy;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.model.schema.sql.metadata.SqlIdentifierMatcher;
import io.micronaut.data.runtime.schema.SchemaContext;
import io.micronaut.data.runtime.schema.SchemaContributor;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanDefinitionReference;
import io.micronaut.inject.DelegatingBeanDefinition;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the development schema reloaders of the SQL modules share: which tables changed between two generations of
 * the application's entities, and generating the schema again. Used in development mode only.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
public final class DevelopmentSchemaChanges {

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentSchemaChanges.class);

    /**
     * A statement that creates a table, which create mode skips for a table that exists, unlike the statements of
     * indexes, sequences and views, which it applies.
     */
    private static final Pattern CREATE_TABLE = Pattern.compile("\\bCREATE\\s+(?:SHARDED\\s+|DUPLICATED\\s+)?TABLE\\b", Pattern.CASE_INSENSITIVE);

    /**
     * An identifier as the query builder writes it: quoted with double quotes, backticks or brackets, or unquoted,
     * where a property placeholder can contain dots. The repetition is possessive: what follows an identifier never
     * needs part of it back, and a possessive loop does not grow the stack with the length of the name.
     */
    private static final String IDENTIFIER = "\"[^\"]*\"|`[^`]*`|\\[[^\\]]*\\]|(?:\\$\\{[^}]*\\}|[^\\s.(\"`\\[])++";

    /**
     * The name, possibly qualified with a schema, of the table a {@code CREATE TABLE} statement creates. The loop over
     * the parts of a qualified name is possessive, as that of an identifier is: nothing after the name needs part of it.
     */
    static final Pattern CREATE_TABLE_NAME = Pattern.compile(
        "\\bCREATE\\s+(?:SHARDED\\s+|DUPLICATED\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?((?:" + IDENTIFIER + ")(?:\\s*\\.\\s*(?:" + IDENTIFIER + "))*+)",
        Pattern.CASE_INSENSITIVE);

    private static final Pattern IDENTIFIER_PART = Pattern.compile(IDENTIFIER);

    private DevelopmentSchemaChanges() {
    }

    /**
     * The tables whose {@code CREATE TABLE} statements differ between the two generations, for a data source with
     * the given packages. Each physical table is compared on its own, by the schema and table name the query
     * builder writes, so an entity renamed to one that keeps its table is compared with it. A removed table is kept,
     * as the schema generation of an application that starts does, and is not reported. The entities are read with the introspector of their own generation: the shared
     * introspector would remember a retired generation's introspections, and keep its classes reachable.
     *
     * @param change The change, with the loader of the new generation
     * @param oldLoader The loader of the running generation
     * @param packages The packages of the data source, none for every package
     * @param dataSource How the schema generator of the running generation builds the tables of the data source
     * @return The changed tables, empty when the loaders are the same
     */
    @SuppressWarnings("ReferenceEquality") // a generation is its loader
    public static List<ChangedTable> changedTables(ClassChangeEvent change,
                                                   ClassLoader oldLoader,
                                                   List<String> packages,
                                                   DataSourceSchema dataSource) {
        ClassLoader newLoader = change.newLoader();
        if (oldLoader == newLoader) {
            return List.of();
        }
        NewContributors newContributors = newContributors(change, dataSource.contributorType());
        BeanIntrospector previousIntrospector = BeanIntrospector.forClassLoader(oldLoader);
        BeanIntrospector currentIntrospector = BeanIntrospector.forClassLoader(newLoader);
        return changedTables(
            persistentEntities(entities(previousIntrospector), packages, previousIntrospector),
            persistentEntities(entities(currentIntrospector), packages, currentIntrospector),
            dataSource,
            contributor -> fate(contributor, change, dataSource.contributorDefinitions().apply(contributor), newContributors.all()),
            newContributors.changed()
        );
    }

    /**
     * @param change The change
     * @param contributorType The type of the contributors the schema generator of the data source is given
     * @return The schema contributor beans of the new generation, by {@link #identity(BeanDefinition) identity}, and
     * those of them that the change set adds or changes, with their names, whose selection of entities is not known
     * before that generation starts, nor whether their requirements are met
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static NewContributors newContributors(ClassChangeEvent change, Class<? extends SchemaContributor> contributorType) {
        Set<String> all = new HashSet<>();
        Map<String, String> changed = new HashMap<>();
        List<BeanDefinitionReference> references = SoftServiceLoader.load(BeanDefinitionReference.class, change.newLoader()).collectAll();
        for (BeanDefinitionReference<?> reference : (List<BeanDefinitionReference<?>>) (List) references) {
            try {
                if (!reference.isPresent() || !contributorType.isAssignableFrom(reference.getBeanType())) {
                    continue;
                }
                BeanDefinition<?> definition = reference.load();
                all.add(identity(definition));
                if (change.affectsDefinition(definition)) {
                    changed.put(identity(definition), name(definition));
                }
            } catch (RuntimeException | LinkageError e) {
                LOG.debug("Cannot read whether bean {} is a changed schema contributor", reference.getBeanDefinitionName(), e);
            }
        }
        return new NewContributors(all, changed);
    }

    /**
     * @return How a contributor bean is matched across generations: by its generated definition, of which each method
     * of a factory has one
     */
    @SuppressWarnings("ReferenceEquality") // a definition that delegates to itself
    private static String identity(BeanDefinition<?> definition) {
        BeanDefinition<?> generated = definition;
        while (generated instanceof DelegatingBeanDefinition<?> delegating && delegating.getTarget() != generated) {
            generated = delegating.getTarget();
        }
        return generated.getClass().getName();
    }

    /**
     * @return How a contributor bean is named: by the class that declares it, a factory's for a factory product
     */
    private static String name(BeanDefinition<?> definition) {
        Class<?> beanType = definition.getBeanType();
        return definition.getDeclaringType().filter(type -> !type.equals(beanType)).orElse(beanType).getName();
    }

    /**
     * @return The {@link #identity(BeanDefinition) identity} of a contributor of the running generation, its class
     * when its bean definition is not known
     */
    static String identity(SchemaContributor contributor, @Nullable BeanDefinition<?> definition) {
        return definition != null ? identity(definition) : contributor.getClass().getName();
    }

    /**
     * @return The name of a contributor of the running generation, its class when its bean definition is not known
     */
    static String name(SchemaContributor contributor, @Nullable BeanDefinition<?> definition) {
        return definition != null ? name(definition) : contributor.getClass().getName();
    }

    /**
     * What becomes of a schema contributor of the running generation in the new one.
     *
     * @param contributor The contributor
     * @param change The change
     * @param definition The bean definition of the contributor, if known: a factory that changed produces a
     * contributor whose own class does not
     * @param newContributors The contributors of the new generation, by identity
     * @return Its fate
     */
    static ContributorFate fate(SchemaContributor contributor,
                                ClassChangeEvent change,
                                @Nullable BeanDefinition<?> definition,
                                Set<String> newContributors) {
        Class<?> type = contributor.getClass();
        // an instance of the new generation, as a reload applied in place recreates the beans before the reloader
        // runs, selects entities as the new generation does; a factory product of a library class is stale with the
        // definition its factory generated
        boolean stale = definition != null ? change.isStaleDefinition(definition) : change.isStaleInstance(contributor);
        if (!(changed(type, change) || change.affectsDefinition(definition)) || !stale) {
            return ContributorFate.CARRIES_OVER;
        }
        if (definition != null) {
            // a bean, which the new generation has if it has a bean of the same identity: a removed factory method
            // leaves its product's class
            return newContributors.contains(identity(definition)) ? ContributorFate.CHANGED : ContributorFate.REMOVED;
        }
        if (type.isHidden()) {
            return ContributorFate.CHANGED;
        }
        try {
            Class.forName(type.getName(), false, change.newLoader());
            return ContributorFate.CHANGED;
        } catch (ClassNotFoundException | LinkageError e) {
            return ContributorFate.REMOVED;
        }
    }

    /**
     * @return Whether the class (a generated subclass such as a proxy included), or a type its behavior comes from, is
     * in the change set: a superclass, an interface whose default methods it inherits, or a class enclosing one of them
     */
    private static boolean changed(Class<?> type, ClassChangeEvent change) {
        Deque<Class<?>> pending = new ArrayDeque<>();
        Set<Class<?>> seen = new HashSet<>();
        pending.add(type);
        while (!pending.isEmpty()) {
            Class<?> c = pending.poll();
            if (c == Object.class || !seen.add(c)) {
                continue;
            }
            if (change.affects(c.getName())) {
                return true;
            }
            if (c.getSuperclass() != null) {
                pending.add(c.getSuperclass());
            }
            pending.addAll(List.of(c.getInterfaces()));
            if (c.getEnclosingClass() != null) {
                pending.add(c.getEnclosingClass());
            }
        }
        return false;
    }

    /**
     * The tables whose {@code CREATE TABLE} statements differ between two versions of the entities. Each physical
     * table is compared on its own, the table of an entity and each join table it creates: a table that only the
     * current version creates, such as the join table of a new association, is one that create mode creates, and is
     * not reported. Tables are matched by the name the query builder writes, with its property placeholders
     * resolved and the identifier rules of {@link SqlIdentifierMatcher} for the dialect, so an entity whose table
     * name changes only in a way the database does not see keeps its table. The entities of the current version that
     * a schema contributor selects are left out, as the schema generator leaves them to the contributor; those of the
     * previous version are not, so that an entity the contributors no longer select, whose existing table create
     * mode keeps, is compared with the table its previous version has.
     *
     * @param previous The entities of the running generation
     * @param current The entities of the new generation
     * @param dataSource How the schema generator of the data source builds its tables
     * @return The changed tables
     */
    static List<ChangedTable> changedTables(Collection<? extends RuntimePersistentEntity<?>> previous,
                                            Collection<? extends RuntimePersistentEntity<?>> current,
                                            DataSourceSchema dataSource) {
        return changedTables(previous, current, dataSource, contributor -> ContributorFate.CARRIES_OVER, Map.of());
    }

    /**
     * The tables whose {@code CREATE TABLE} statements differ between two versions of the entities, when some schema
     * contributors of the running generation may change. How a changed contributor selects entities in the new
     * generation is not known before that generation starts, so the new version's entities are selected by the
     * contributors that carry over only, and an entity a changed contributor selects is compared as an ordinary
     * table: no change is missed. Any contributor whose selection is not known, a changed one or one the new
     * generation adds, may build a changed table in the new generation, and keep it up to date: each changed table
     * is then reported with those contributors.
     *
     * @param previous The entities of the running generation
     * @param current The entities of the new generation
     * @param dataSource How the schema generator of the running generation builds the tables of the data source
     * @param fates What becomes of each schema contributor of the running generation in the new one
     * @param changedContributors The names of the schema contributors of the new generation that are added or changed,
     * by identity
     * @return The changed tables
     */
    static List<ChangedTable> changedTables(Collection<? extends RuntimePersistentEntity<?>> previous,
                                            Collection<? extends RuntimePersistentEntity<?>> current,
                                            DataSourceSchema dataSource,
                                            Function<SchemaContributor, ContributorFate> fates,
                                            Map<String, String> changedContributors) {
        // the contributors whose selection in the new generation is not known: changed or added ones, unless the
        // context already has an instance of the new generation, which selects as the new generation does
        Map<String, String> unknownContributors = new HashMap<>(changedContributors);
        List<SchemaContributor> incoming = new ArrayList<>(dataSource.contributors().size());
        for (SchemaContributor contributor : dataSource.contributors()) {
            ContributorFate fate = fates.apply(contributor);
            if (fate == ContributorFate.CHANGED) {
                BeanDefinition<?> definition = dataSource.contributorDefinitions().apply(contributor);
                unknownContributors.put(identity(contributor, definition), name(contributor, definition));
            }
            if (fate == ContributorFate.CARRIES_OVER) {
                incoming.add(contributor);
            } else {
                LOG.debug("Schema contributor {} changes, its entities are compared as ordinary tables", contributor.getClass().getName());
            }
        }
        for (SchemaContributor contributor : incoming) {
            unknownContributors.remove(identity(contributor, dataSource.contributorDefinitions().apply(contributor)));
        }
        List<String> mayBuild = List.copyOf(new TreeSet<>(unknownContributors.values()));
        Map<List<String>, TableDefinition> currentTables = tables(select(current, dataSource, incoming), dataSource);
        List<ChangedTable> changed = new ArrayList<>();
        for (Map.Entry<List<String>, TableDefinition> previousTable : tables(new ArrayList<>(previous), dataSource).entrySet()) {
            TableDefinition currentTable = currentTables.get(previousTable.getKey());
            if (currentTable != null && !currentTable.statement().equals(previousTable.getValue().statement())) {
                changed.add(new ChangedTable(currentTable.entity(), currentTable.table(), mayBuild));
            }
        }
        return changed;
    }

    /**
     * Generates the schema again, by recreating the schema generator, or by creating it when a bean it depends on
     * was recreated before it, which destroyed it with its dependents. A context that does not track bean
     * dependencies keeps the schema as it is.
     *
     * @param beanContext The context
     * @param generatorType The type of the schema generator
     */
    public static void regenerate(BeanContext beanContext, Class<?> generatorType) {
        if (!(beanContext instanceof WatchableBeanContext context)) {
            return;
        }
        List<Object> generators = new ArrayList<>();
        for (BeanRegistration<?> registration : beanContext.getActiveBeanRegistrations(generatorType)) {
            generators.add(registration.bean());
        }
        if (generators.isEmpty()) {
            if (beanContext.containsBean(generatorType)) {
                beanContext.getBean(generatorType);
            }
            return;
        }
        for (Object generator : generators) {
            context.recreate(generator);
        }
    }

    /**
     * The entities of a generation that a data source creates tables for.
     */
    private static List<RuntimePersistentEntity<Object>> persistentEntities(Map<String, BeanIntrospection<Object>> entities,
                                                                            List<String> packages,
                                                                            BeanIntrospector introspector) {
        List<RuntimePersistentEntity<Object>> persistentEntities = new ArrayList<>();
        for (Map.Entry<String, BeanIntrospection<Object>> entity : entities.entrySet()) {
            if (!inPackages(packages, entity.getKey())) {
                continue;
            }
            try {
                persistentEntities.add(new GenerationEntity<>(entity.getValue(), introspector));
            } catch (RuntimeException | LinkageError e) {
                LOG.debug("Cannot read the table of entity {}", entity.getKey(), e);
            }
        }
        return persistentEntities;
    }

    /**
     * The {@code CREATE TABLE} statements of the entities, without those of their indexes, sequences and views, which
     * create mode applies, by the key of the table each creates, with property placeholders resolved and the name of
     * the table as the database stores it. The table of an entity is kept over a join table of the same name, as the
     * schema generator does, and of entities that create the same table, the first is kept.
     */
    private static Map<List<String>, TableDefinition> tables(List<PersistentEntity> entities,
                                                             DataSourceSchema dataSource) {
        SqlQueryBuilder builder = dataSource.builder();
        SqlIdentifierMatcher identifiers = identifierMatcher(builder.getDialect());
        Map<List<String>, TableDefinition> entityTables = new LinkedHashMap<>();
        Map<List<String>, TableDefinition> otherTables = new LinkedHashMap<>();
        for (PersistentEntity entity : entities) {
            try {
                List<String> entityTable = tableKey(dataSource.resolve(builder.getTableName(entity)), identifiers);
                for (String created : builder.buildCreateTableStatements(entity, dataSource.definitionProviders())) {
                    String statement = dataSource.resolve(created);
                    Matcher matcher = CREATE_TABLE_NAME.matcher(statement);
                    if (matcher.find()) {
                        List<String> table = tableKey(matcher.group(1), identifiers);
                        String storedName = storedName(matcher.group(1), identifiers);
                        // the statement with the key of the table, which a change of the name that keeps the table
                        // does not change
                        String definition = statement.substring(0, matcher.start(1)) + table + statement.substring(matcher.end(1));
                        (table.equals(entityTable) ? entityTables : otherTables)
                            .putIfAbsent(table, new TableDefinition(entity.getName(), storedName, definition));
                    } else if (CREATE_TABLE.matcher(statement).find()) {
                        LOG.debug("Cannot read the table name of statement {}", statement);
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                LOG.debug("Cannot read the tables of entity {}", entity.getName(), e);
            }
        }
        Map<List<String>, TableDefinition> tables = new LinkedHashMap<>(otherTables);
        tables.putAll(entityTables);
        return tables;
    }

    /**
     * The entities the schema generator creates tables for, selected as it selects them: the contributors are asked
     * in order, each with the entities the contributors before it left, and the schema generator creates the tables
     * of the entities none selects.
     */
    private static List<PersistentEntity> select(Collection<? extends RuntimePersistentEntity<?>> entities,
                                                 DataSourceSchema dataSource,
                                                 List<? extends SchemaContributor> contributors) {
        List<PersistentEntity> remaining = new ArrayList<>(entities);
        if (contributors.isEmpty()) {
            return remaining;
        }
        SchemaContext context = new SchemaContext(dataSource.name(), dataSource.builder().getDialect(), dataSource.dialectVersion(),
            SchemaGenerate.CREATE, remaining);
        for (SchemaContributor contributor : contributors) {
            try {
                remaining.removeAll(contributor.selectEntities(context, List.copyOf(remaining)));
            } catch (RuntimeException | LinkageError e) {
                LOG.debug("Cannot read the entities schema contributor {} selects", contributor, e);
            }
        }
        return remaining;
    }

    /**
     * The table a name written by the query builder refers to, by the rules of {@link SqlIdentifierMatcher} for the
     * dialect, with the identifier case its database has by default: so {@code book} and {@code "BOOK"} are the same
     * table on Oracle (unlike {@code "book"}), {@code `book`} and {@code `BOOK`} on H2, which converts backtick quoted names like unquoted
     * ones, and {@code book} and {@code "book"} on PostgreSQL. SQLite compares names without case. Whether MySQL and
     * SQL Server do depends on the server's configuration, so their names are compared as written: a table renamed in
     * case only is not reported, since it may be a new table, and the warning would recommend dropping it.
     *
     * @param name The name, possibly qualified with a schema
     * @param dialect The dialect
     * @return The keys of the identifiers of the table, its schema first if it has one
     */
    static List<String> tableKey(String name, Dialect dialect) {
        return tableKey(name, identifierMatcher(dialect));
    }

    private static List<String> tableKey(String name, SqlIdentifierMatcher identifiers) {
        List<String> key = new ArrayList<>(2);
        Matcher part = IDENTIFIER_PART.matcher(name);
        while (part.find()) {
            key.add(identifiers.tableKey(storedIdentifier(part.group(), identifiers)));
        }
        return List.copyOf(key);
    }

    /**
     * @return The name, possibly qualified with a schema, as the database stores it, its identifiers separated by dots
     */
    private static String storedName(String name, SqlIdentifierMatcher identifiers) {
        List<String> stored = new ArrayList<>(2);
        Matcher part = IDENTIFIER_PART.matcher(name);
        while (part.find()) {
            stored.add(storedIdentifier(part.group(), identifiers));
        }
        return String.join(".", stored);
    }

    /**
     * An identifier of a statement as the database stores it. The rules of {@link SqlIdentifierMatcher} are those of
     * a mapped name, which the query builder writes in upper case when it quotes it for Oracle; a quoted name in a
     * statement, such as one a property placeholder resolved to after it was quoted, is stored by Oracle as it is.
     */
    private static String storedIdentifier(String identifier, SqlIdentifierMatcher identifiers) {
        char first = identifier.charAt(0);
        boolean quoted = first == '"' || first == '`' || first == '[';
        String name = quoted ? identifier.substring(1, identifier.length() - 1) : identifier;
        return quoted && identifiers.dialect() == Dialect.ORACLE ? name : identifiers.resolve(name, quoted);
    }

    /**
     * The identifier rules of a database of the dialect without its connection, with the case its unquoted names
     * have by default, and table names compared as written where the server's configuration decides their case.
     */
    private static SqlIdentifierMatcher identifierMatcher(Dialect dialect) {
        return switch (dialect) {
            case POSTGRES -> SqlIdentifierMatcher.of(dialect, IdentifierNamingStrategy.LOWER, false);
            case MYSQL, SQL_SERVER -> new SqlIdentifierMatcher(dialect, IdentifierNamingStrategy.MIXED, true, true);
            case SQLITE -> SqlIdentifierMatcher.of(dialect, IdentifierNamingStrategy.MIXED, false);
            default -> SqlIdentifierMatcher.of(dialect, IdentifierNamingStrategy.UPPER, false);
        };
    }

    private static boolean inPackages(List<String> packages, String className) {
        if (CollectionUtils.isEmpty(packages)) {
            return true;
        }
        for (String packageName : packages) {
            if (className.startsWith(packageName + '.')) {
                return true;
            }
        }
        return false;
    }

    /**
     * The entities a generation has that the schema generation creates a table for, by class name.
     *
     * @param introspector The introspector of the generation
     * @return The introspections of the entities
     */
    private static Map<String, BeanIntrospection<Object>> entities(BeanIntrospector introspector) {
        Map<String, BeanIntrospection<Object>> entities = new LinkedHashMap<>();
        Collection<BeanIntrospection<Object>> introspections = introspector.findIntrospections(MappedEntity.class);
        for (BeanIntrospection<Object> introspection : introspections) {
            Class<Object> type = introspection.getBeanType();
            // as the schema generators select them: no inner or abstract classes, and no JSON sub-views
            if (type.getName().contains("$") || Modifier.isAbstract(type.getModifiers()) || introspection.hasAnnotation(JsonSubView.class)) {
                continue;
            }
            entities.put(type.getName(), introspection);
        }
        return entities;
    }

    /**
     * The schema contributor beans of the new generation, by identity.
     *
     * @param all All of them
     * @param changed The names of those the change set adds or changes, by identity
     */
    record NewContributors(Set<String> all, Map<String, String> changed) {
    }

    /**
     * A table whose definition changed.
     *
     * @param entity The entity class name
     * @param table The table, its schema and name separated by a dot, as the database stores them
     * @param contributors The schema contributors, changed or added, whose selection of entities in the new generation
     * is not known, any of which may build the table, and keep it up to date
     */
    public record ChangedTable(String entity, String table, List<String> contributors) {

        /**
         * A changed table that the schema generator builds.
         *
         * @param entity The entity class name
         * @param table The table, its schema and name separated by a dot, as the database stores them
         */
        public ChangedTable(String entity, String table) {
            this(entity, table, List.of());
        }
    }

    /**
     * What becomes of a schema contributor of the running generation in the new one.
     */
    enum ContributorFate {
        /**
         * It selects entities as the new generation does: neither its class nor a type its behavior comes from
         * changes, or it is an instance of the new generation.
         */
        CARRIES_OVER,
        /**
         * An instance of the running generation whose class, or a type its behavior comes from, the new generation
         * changes.
         */
        CHANGED,
        /**
         * The new generation does not have its class.
         */
        REMOVED
    }


    /**
     * How the schema generator of a data source builds its tables.
     *
     * @param name The name of the data source
     * @param builder The query builder of the data source
     * @param dialectVersion The configured version of the dialect, if any
     * @param definitionProviders The providers of vendor-specific definitions
     * @param contributors The schema contributors of the data source's schema generator, in order
     * @param placeholderResolver The resolver of the property placeholders in names, none to keep them as written
     * @param contributorType The type of the contributors the schema generator is given, such as the contributors of
     * one driver
     * @param contributorDefinitions The bean definition of each contributor, null if not known
     */
    public record DataSourceSchema(String name,
                                   SqlQueryBuilder builder,
                                   @Nullable String dialectVersion,
                                   List<DefinitionProvider> definitionProviders,
                                   List<? extends SchemaContributor> contributors,
                                   @Nullable PropertyPlaceholderResolver placeholderResolver,
                                   Class<? extends SchemaContributor> contributorType,
                                   Function<SchemaContributor, @Nullable BeanDefinition<?>> contributorDefinitions) {

        /**
         * Resolves the property placeholders of a statement or a name, as the schema generator does.
         *
         * @param sql The statement or name
         * @return It with its placeholders resolved
         */
        String resolve(String sql) {
            if (placeholderResolver != null && sql.contains(placeholderResolver.getPrefix())) {
                return placeholderResolver.resolveRequiredPlaceholders(sql);
            }
            return sql;
        }
    }

    /**
     * The statement that creates a table, and the entity it was built for.
     *
     * @param entity The entity class name
     * @param table The table, its schema and name separated by a dot, as the database stores them
     * @param statement The {@code CREATE TABLE} statement, with the key of the table
     */
    private record TableDefinition(String entity, String table, String statement) {
    }

    /**
     * An entity of one generation, whose associated entities are read with the introspector of that generation
     * only.
     *
     * @param <T> The entity type
     */
    private static final class GenerationEntity<T> extends RuntimePersistentEntity<T> {

        private final BeanIntrospector introspector;

        GenerationEntity(BeanIntrospection<T> introspection, BeanIntrospector introspector) {
            super(introspection);
            this.introspector = introspector;
        }

        @Override
        protected RuntimePersistentEntity<T> getEntity(Class<T> type) {
            return new GenerationEntity<>(introspector.getIntrospection(type), introspector);
        }
    }
}
