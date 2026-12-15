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
import io.micronaut.context.env.Environment;
import io.micronaut.context.env.PropertyPlaceholderResolver;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.context.watch.ClassChangeWatcher;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.order.OrderUtil;
import io.micronaut.core.order.Ordered;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.runtime.config.DevelopmentSchemaChanges;
import io.micronaut.data.runtime.config.SchemaGenerate;
import io.micronaut.data.runtime.schema.SchemaContributor;
import io.micronaut.inject.BeanDefinition;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;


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

    private final BeanContext beanContext;

    /**
     * @param beanContext The context, watched when it can be
     */
    DevelopmentSchemaReloader(BeanContext beanContext) {
        this.beanContext = beanContext;
        if (beanContext instanceof WatchableBeanContext watchable) {
            watchable.classChanges().watch(new SchemaWatcher());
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
            warnChangedTables(configurations, change);
        }
        if (!restart) {
            DevelopmentSchemaChanges.regenerate(beanContext, SchemaGenerator.class);
        }
    }

    /**
     * Warns about the entities whose table definition differs between the two generations, whose tables a schema
     * generation in create mode keeps as they were.
     *
     * @param configurations The configurations that generate their schema in create mode
     * @param change The change, with the loader of the new generation
     */
    private void warnChangedTables(List<DataJdbcConfiguration> configurations, ClassChangeEvent change) {
        List<DefinitionProvider> definitionProviders = new ArrayList<>(beanContext.getBeansOfType(DefinitionProvider.class));
        // each contributor with its bean definition, prototypes included: a factory that changed produces a contributor
        // whose class does not
        List<BeanRegistration<JdbcSchemaContributor>> registrations = new ArrayList<>(beanContext.getBeanRegistrations(JdbcSchemaContributor.class));
        List<JdbcSchemaContributor> contributors = new ArrayList<>(registrations.size());
        for (BeanRegistration<JdbcSchemaContributor> registration : registrations) {
            contributors.add(registration.bean());
        }
        OrderUtil.sort(contributors);
        Function<SchemaContributor, @Nullable BeanDefinition<?>> contributorDefinitions = contributor -> definition(registrations, contributor);
        PropertyPlaceholderResolver placeholderResolver = beanContext.findBean(Environment.class)
            .map(Environment::getPlaceholderResolver)
            .orElse(null);
        // the generator of the running generation, which knows the version it detected: not created here
        SchemaGenerator generator = null;
        for (BeanRegistration<SchemaGenerator> registration : beanContext.getActiveBeanRegistrations(SchemaGenerator.class)) {
            generator = registration.bean();
        }
        for (DataJdbcConfiguration configuration : configurations) {
            // the version the schema was generated with, which the contributors saw and the tables were built for
            String dialectVersion = generator != null ? generator.generatedDialectVersion(configuration) : configuration.getDialectOptions().getVersion();
            SqlQueryBuilder builder = new SqlQueryBuilder(configuration.getDialect(), dialectVersion);
            for (DevelopmentSchemaChanges.ChangedTable changed : DevelopmentSchemaChanges.changedTables(change, beanContext.getClassLoader(), configuration.getPackages(),
                new DevelopmentSchemaChanges.DataSourceSchema(configuration.getName(), builder, dialectVersion,
                    definitionProviders, contributors, placeholderResolver, JdbcSchemaContributor.class, contributorDefinitions))) {
                if (!changed.contributors().isEmpty()) {
                    LOG.warn("""
                        The table [{}] of entity {} changed, and so did schema contributors {}, which may build it in the \
                        new generation: if one does, the table is up to date. If none does, data source [{}] \
                        generates its schema in CREATE mode, which only creates missing tables, so a database that outlives \
                        the application keeps the previous table: set datasources.{}.schema-generate=CREATE_DROP in \
                        application-dev.properties (this drops and recreates the tables, and their rows, on each restart), \
                        or drop the table yourself.""",
                        changed.table(), changed.entity(), changed.contributors(), configuration.getName(), configuration.getName());
                    continue;
                }
                LOG.warn("""
                    The table [{}] of entity {} changed, but data source [{}] generates its schema in CREATE mode, \
                    which only creates missing tables: a database that outlives the application keeps the previous table. \
                    To have the schema follow entity changes in development, set datasources.{}.schema-generate=CREATE_DROP \
                    in application-dev.properties (this drops and recreates the tables, and their rows, on each restart), \
                    or drop the table yourself.""",
                    changed.table(), changed.entity(), configuration.getName(), configuration.getName());
            }
        }
    }

    /**
     * @return The bean definition of the contributor instance, if it is registered
     */
    @SuppressWarnings("ReferenceEquality") // the registration of this instance
    private static @Nullable BeanDefinition<?> definition(List<BeanRegistration<JdbcSchemaContributor>> registrations, SchemaContributor contributor) {
        for (BeanRegistration<JdbcSchemaContributor> registration : registrations) {
            if (registration.bean() == contributor) {
                return registration.getBeanDefinition();
            }
        }
        return null;
    }

    /**
     * Follows the class changes after the data beans are recreated, so that the schema is generated from the entity
     * registry of the new generation.
     */
    private final class SchemaWatcher implements ClassChangeWatcher, Ordered {
        @Override
        public void onChange(ClassChangeEvent change) {
            onClassChange(change);
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }
}
