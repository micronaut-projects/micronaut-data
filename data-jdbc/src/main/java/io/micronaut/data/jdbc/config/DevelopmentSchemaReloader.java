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
package io.micronaut.data.jdbc.config;

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.runtime.config.SchemaGenerate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Keeps the schema that {@link SchemaGenerator} generates in step with the entities in development mode, as far as
 * the configured schema generation allows. It exists only in development mode, so nothing of it is on the path of a
 * query, nor of the schema generation of an application in production.
 *
 * <ul>
 *     <li>A change applied in place that retires a classloader generates the schema again, as the application did as
 *     it started, by recreating the schema generator.</li>
 *     <li>A change that restarts the application, or that is applied in place and retires a classloader, warns about
 *     each entity whose table definition changed, for each data source that generates its schema in
 *     {@link SchemaGenerate#CREATE} mode. {@code CREATE} only creates the tables that do not exist, so the table of
 *     the previous version of an entity, without the columns it gained, is kept in a database that outlives the
 *     application: a retained connection pool, an in-memory database kept open, or a database server. Nothing is
 *     dropped: the warning recommends {@link SchemaGenerate#CREATE_DROP} for the development environment, whose
 *     schema follows the entities on each restart, at the cost of the rows.</li>
 * </ul>
 *
 * <p>A change that redefines classes in place, without retiring a classloader, is ignored: it changes method bodies
 * only, and the entities keep their properties.</p>
 *
 * <p>It holds the context only, never a data source nor an entity.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
@Context
@DevelopmentActive
final class DevelopmentSchemaReloader {

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentSchemaReloader.class);
    private static final Pattern CREATE_TABLE = Pattern.compile("\\bCREATE\\s+(?:SHARDED\\s+|DUPLICATED\\s+)?TABLE\\b", Pattern.CASE_INSENSITIVE);

    private final BeanContext beanContext;

    /**
     * @param beanContext The context, watched when it can be
     */
    DevelopmentSchemaReloader(BeanContext beanContext) {
        this.beanContext = beanContext;
        if (beanContext instanceof WatchableBeanContext watchable) {
            watchable.classChanges().watch(this::onClassChange);
        }
    }

    private void onClassChange(ClassChangeEvent change) {
        boolean restart = change.strategy() == ReloadStrategy.RESTART;
        if (!restart && change.retiredLoaders().isEmpty()) {
            return;
        }
        List<DataJdbcConfiguration> configurations = new ArrayList<>();
        for (DataJdbcConfiguration configuration : beanContext.getBeansOfType(DataJdbcConfiguration.class)) {
            if (configuration.isEnabled() && configuration.getSchemaGenerate() == SchemaGenerate.CREATE) {
                configurations.add(configuration);
            }
        }
        if (!configurations.isEmpty() && !change.changes().isEmpty()) {
            warnChangedTables(configurations, beanContext.getClassLoader(), change.newLoader());
        }
        if (!restart) {
            regenerate();
        }
    }

    /**
     * Warns about the tables whose definition differs between the two generations, which a schema generation in
     * create mode keeps as they were. A table is matched by its qualified name, whichever entity maps to it, and only
     * the statements that create it are compared: create mode applies an index or a view that changed.
     *
     * @param configurations The configurations that generate their schema in create mode
     * @param oldLoader The loader of the running generation
     * @param newLoader The loader of the new generation
     */
    @SuppressWarnings("ReferenceEquality") // a generation is its loader
    private void warnChangedTables(List<DataJdbcConfiguration> configurations, ClassLoader oldLoader, ClassLoader newLoader) {
        if (oldLoader == newLoader) {
            return;
        }
        BeanIntrospector previousIntrospector = BeanIntrospector.forClassLoader(oldLoader);
        BeanIntrospector currentIntrospector = BeanIntrospector.forClassLoader(newLoader);
        Map<String, BeanIntrospection<Object>> before = entities(previousIntrospector);
        Map<String, BeanIntrospection<Object>> after = entities(currentIntrospector);
        List<DefinitionProvider> definitionProviders = new ArrayList<>(beanContext.getBeansOfType(DefinitionProvider.class));
        for (DataJdbcConfiguration configuration : configurations) {
            SqlQueryBuilder builder = new SqlQueryBuilder(configuration.getDialect(), configuration.getDialectOptions().getVersion());
            Map<String, RuntimePersistentEntity<Object>> currentTables = tables(configuration, after, currentIntrospector);
            // a removed table is kept, as the schema generation of an application that starts keeps it
            for (Map.Entry<String, RuntimePersistentEntity<Object>> previous : tables(configuration, before, previousIntrospector).entrySet()) {
                RuntimePersistentEntity<Object> current = currentTables.get(previous.getKey());
                if (current == null) {
                    continue;
                }
                RuntimePersistentEntity<Object> previousEntity = previous.getValue();
                try {
                    if (!tableStatements(builder, previousEntity, definitionProviders).equals(tableStatements(builder, current, definitionProviders))) {
                        LOG.warn("""
                            The table [{}] of entity {} changed, but data source [{}] generates its schema in CREATE mode, \
                            which only creates missing tables: a database that outlives the application keeps the previous table. \
                            To have the schema follow entity changes in development, set datasources.{}.schema-generate=CREATE_DROP \
                            in application-dev.properties (this drops and recreates the tables, and their rows, on each restart), \
                            or drop the table yourself.""",
                            current.getPersistedName(), current.getName(), configuration.getName(), configuration.getName());
                    }
                } catch (RuntimeException | LinkageError e) {
                    LOG.debug("Cannot compare the table of entity {}", current.getName(), e);
                }
            }
        }
    }

    /**
     * The entities of a generation that a configuration creates tables for, by schema and table name. The names are
     * not quoted: an entity whose table is escaped in one generation and not in the other keeps the same table.
     */
    private static Map<String, RuntimePersistentEntity<Object>> tables(DataJdbcConfiguration configuration,
                                                                      Map<String, BeanIntrospection<Object>> entities,
                                                                      BeanIntrospector introspector) {
        Map<String, RuntimePersistentEntity<Object>> tables = new LinkedHashMap<>();
        for (Map.Entry<String, BeanIntrospection<Object>> entity : entities.entrySet()) {
            if (!inPackages(configuration, entity.getKey())) {
                continue;
            }
            try {
                RuntimePersistentEntity<Object> persistentEntity = new GenerationEntity<>(entity.getValue(), introspector);
                tables.putIfAbsent(tableKey(persistentEntity), persistentEntity);
            } catch (RuntimeException | LinkageError e) {
                LOG.debug("Cannot read the table of entity {}", entity.getKey(), e);
            }
        }
        return tables;
    }

    private static String tableKey(RuntimePersistentEntity<Object> entity) {
        String schema = entity.getAnnotationMetadata().stringValue(MappedEntity.class, "schema").orElse("");
        return schema + '.' + entity.getPersistedName();
    }

    /**
     * The statements that create the tables of an entity, without those of its indexes, sequences and views, which
     * create mode applies.
     */
    private static List<String> tableStatements(SqlQueryBuilder builder, RuntimePersistentEntity<Object> entity,
                                                List<DefinitionProvider> definitionProviders) {
        List<String> statements = new ArrayList<>();
        for (String statement : builder.buildCreateTableStatements(entity, definitionProviders)) {
            if (CREATE_TABLE.matcher(statement).find()) {
                statements.add(statement);
            }
        }
        return statements;
    }

    private static boolean inPackages(DataJdbcConfiguration configuration, String className) {
        List<String> packages = configuration.getPackages();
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
            // as the schema generator selects them: no inner or abstract classes, and no JSON sub-views
            if (type.getName().contains("$") || Modifier.isAbstract(type.getModifiers()) || introspection.hasAnnotation(JsonSubView.class)) {
                continue;
            }
            entities.put(type.getName(), introspection);
        }
        return entities;
    }

    /**
     * Generates the schema again, by recreating the schema generator, or by creating it when a bean it depends on
     * was recreated before it, which destroyed it with its dependents.
     */
    private void regenerate() {
        if (!(beanContext instanceof WatchableBeanContext context)) {
            return;
        }
        List<Object> generators = new ArrayList<>();
        for (BeanRegistration<SchemaGenerator> registration : beanContext.getActiveBeanRegistrations(SchemaGenerator.class)) {
            generators.add(registration.bean());
        }
        if (generators.isEmpty()) {
            beanContext.getBean(SchemaGenerator.class);
            return;
        }
        for (Object generator : generators) {
            // false in a context that does not track bean dependencies: the schema is kept as it is
            context.recreate(generator);
        }
    }

    /**
     * An entity of one generation, whose associated entities are read with the introspector of that generation
     * only. The shared introspector would remember a retired generation's introspections for as long as memory
     * allows, after the runtime forgot them as it retired the generation, and keep its classes reachable.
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
