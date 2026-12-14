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
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
     * where a property placeholder can contain dots.
     */
    private static final String IDENTIFIER = "\"[^\"]*\"|`[^`]*`|\\[[^\\]]*\\]|(?:\\$\\{[^}]*\\}|[^\\s.(\"`\\[])+";

    /**
     * The name, possibly qualified with a schema, of the table a {@code CREATE TABLE} statement creates.
     */
    private static final Pattern CREATE_TABLE_NAME = Pattern.compile(
        "\\bCREATE\\s+(?:SHARDED\\s+|DUPLICATED\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?((?:" + IDENTIFIER + ")(?:\\s*\\.\\s*(?:" + IDENTIFIER + "))*)",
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
     * @param oldLoader The loader of the running generation
     * @param newLoader The loader of the new generation
     * @param packages The packages of the data source, none for every package
     * @param builder The query builder of the data source
     * @param definitionProviders The providers of vendor-specific definitions
     * @return The changed tables, empty when the loaders are the same
     */
    @SuppressWarnings("ReferenceEquality") // a generation is its loader
    public static List<ChangedTable> changedTables(ClassLoader oldLoader,
                                                   ClassLoader newLoader,
                                                   List<String> packages,
                                                   SqlQueryBuilder builder,
                                                   List<DefinitionProvider> definitionProviders) {
        if (oldLoader == newLoader) {
            return List.of();
        }
        BeanIntrospector previousIntrospector = BeanIntrospector.forClassLoader(oldLoader);
        BeanIntrospector currentIntrospector = BeanIntrospector.forClassLoader(newLoader);
        return changedTables(
            persistentEntities(entities(previousIntrospector), packages, previousIntrospector),
            persistentEntities(entities(currentIntrospector), packages, currentIntrospector),
            builder,
            definitionProviders
        );
    }

    /**
     * The tables whose {@code CREATE TABLE} statements differ between two versions of the entities. Each physical
     * table is compared on its own, the table of an entity and each join table it creates: a table that only the
     * current version creates, such as the join table of a new association, is one that create mode creates, and is
     * not reported. Tables are matched by the name the query builder writes, with the identifier rules of its
     * dialect, so an entity whose table name changes only in a way the database does not see keeps its table.
     *
     * @param previous The entities of the running generation
     * @param current The entities of the new generation
     * @param builder The query builder of the data source
     * @param definitionProviders The providers of vendor-specific definitions
     * @return The changed tables
     */
    static List<ChangedTable> changedTables(Collection<? extends RuntimePersistentEntity<?>> previous,
                                            Collection<? extends RuntimePersistentEntity<?>> current,
                                            SqlQueryBuilder builder,
                                            List<DefinitionProvider> definitionProviders) {
        Map<List<String>, TableDefinition> currentTables = tables(current, builder, definitionProviders);
        List<ChangedTable> changed = new ArrayList<>();
        for (Map.Entry<List<String>, TableDefinition> previousTable : tables(previous, builder, definitionProviders).entrySet()) {
            TableDefinition currentTable = currentTables.get(previousTable.getKey());
            if (currentTable != null && !currentTable.statement().equals(previousTable.getValue().statement())) {
                changed.add(new ChangedTable(currentTable.entity(), String.join(".", previousTable.getKey())));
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
     * create mode applies, by the table each creates, with the name of the table as the database stores it. The
     * table of an entity is kept over a join table of the same name, as the schema generator does, and of entities
     * that create the same table, the first is kept.
     */
    private static Map<List<String>, TableDefinition> tables(Collection<? extends RuntimePersistentEntity<?>> entities,
                                                             SqlQueryBuilder builder,
                                                             List<DefinitionProvider> definitionProviders) {
        Map<List<String>, TableDefinition> entityTables = new LinkedHashMap<>();
        Map<List<String>, TableDefinition> otherTables = new LinkedHashMap<>();
        for (RuntimePersistentEntity<?> entity : entities) {
            try {
                List<String> entityTable = tableKey(builder.getTableName(entity), builder.getDialect());
                for (String statement : builder.buildCreateTableStatements(entity, definitionProviders)) {
                    Matcher matcher = CREATE_TABLE_NAME.matcher(statement);
                    if (matcher.find()) {
                        List<String> table = tableKey(matcher.group(1), builder.getDialect());
                        // the statement with the table as the database stores it, which a change of the name that
                        // keeps the table does not change
                        String definition = statement.substring(0, matcher.start(1)) + table + statement.substring(matcher.end(1));
                        (table.equals(entityTable) ? entityTables : otherTables)
                            .putIfAbsent(table, new TableDefinition(entity.getName(), definition));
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
     * The table a name written by the query builder refers to: a quoted identifier as it is, an unquoted one folded
     * to the case the database stores it in, so that {@code book} and {@code "BOOK"} are the same table on Oracle,
     * and {@code book} and {@code "book"} on PostgreSQL. SQLite compares names without case, quoted or not. A name on
     * MySQL or SQL Server is kept as it is written: whether they compare table names with case depends on the
     * server's configuration, and names that differ in case only can be two tables.
     *
     * @param name The name, possibly qualified with a schema
     * @param dialect The dialect
     * @return The identifiers of the table, its schema first if it has one
     */
    static List<String> tableKey(String name, Dialect dialect) {
        List<String> key = new ArrayList<>(2);
        Matcher part = IDENTIFIER_PART.matcher(name);
        while (part.find()) {
            String identifier = part.group();
            char first = identifier.charAt(0);
            boolean quoted = first == '"' || first == '`' || first == '[';
            String unquoted = quoted ? identifier.substring(1, identifier.length() - 1) : identifier;
            key.add(switch (dialect) {
                case MYSQL, SQL_SERVER -> unquoted;
                case SQLITE -> unquoted.toLowerCase(Locale.ROOT);
                case POSTGRES -> quoted ? unquoted : unquoted.toLowerCase(Locale.ROOT);
                default -> quoted ? unquoted : unquoted.toUpperCase(Locale.ROOT);
            });
        }
        return List.copyOf(key);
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
     * A table whose definition changed.
     *
     * @param entity The entity class name
     * @param table The table, its schema and name separated by a dot, as the database stores them
     */
    public record ChangedTable(String entity, String table) {
    }

    /**
     * The statement that creates a table, and the entity it was built for.
     *
     * @param entity The entity class name
     * @param statement The {@code CREATE TABLE} statement, with the name of the table as the database stores it
     */
    private record TableDefinition(String entity, String statement) {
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
