/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.r2dbc.config;

import io.micronaut.context.BeanLocator;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.Environment;
import io.micronaut.context.env.PropertyPlaceholderResolver;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.JsonView;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.builder.sql.SqlSchemaCreateOptions;
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.r2dbc.operations.R2dbcSchemaHandler;
import io.micronaut.data.runtime.config.DataSettings;
import io.micronaut.data.runtime.config.SchemaGenerate;
import io.micronaut.data.runtime.config.SqlDialectOptionsConfiguration;
import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils;
import io.micronaut.data.runtime.schema.SchemaContext;
import io.micronaut.data.runtime.schema.SchemaContributions;
import io.r2dbc.spi.Connection;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Schema generation for R2DBC.
 *
 * @author graemerocher
 * @since 1.0.0
 */
@Context
@Internal
public class R2dbcSchemaGenerator {
    private static final Logger LOG = LoggerFactory.getLogger(R2dbcSchemaGenerator.class);
    private static final int DDL_LITERAL_LENGTH = 4000;
    private final List<DataR2dbcConfiguration> configurations;
    private final R2dbcSchemaHandler schemaHandler;
    private final List<DefinitionProvider> definitionProviders;
    private final List<R2dbcSchemaContributor> schemaContributors;

    /**
     * The dialect version the schema of each data source was generated with, by data source name, when one was
     * configured or detected: the development schema reloader builds the tables it compares with it.
     */
    private final Map<String, String> generatedDialectVersions = new ConcurrentHashMap<>();

    /**
     * The schema contributor that selected each entity, by entity name, as the schema of each data source was
     * generated, by data source name: the development schema reloader names a changed contributor that built a table.
     */
    private final Map<String, Map<String, String>> generatedEntityContributors = new ConcurrentHashMap<>();

    /**
     * Default constructor.
     *
     * @param configurations     The configurations.
     * @param schemaHandler      The schema handler
     * @param definitionProviders Providers of vendor-specific SQL definitions
     */
    public R2dbcSchemaGenerator(List<DataR2dbcConfiguration> configurations,
                                R2dbcSchemaHandler schemaHandler,
                                List<DefinitionProvider> definitionProviders) {
        this(configurations, schemaHandler, definitionProviders, List.of());
    }

    /**
     * Constructor with schema contributors.
     *
     * @param configurations      The configurations.
     * @param schemaHandler       The schema handler
     * @param definitionProviders Providers of vendor-specific SQL definitions
     * @param schemaContributors  Contributors that generate the schema of some entities, such as the tables and property graphs of graph entities
     * @since 5.3.0
     */
    @Inject
    public R2dbcSchemaGenerator(List<DataR2dbcConfiguration> configurations,
                                R2dbcSchemaHandler schemaHandler,
                                List<DefinitionProvider> definitionProviders,
                                List<R2dbcSchemaContributor> schemaContributors) {
        this.schemaContributors = schemaContributors == null ? java.util.Collections.emptyList() : schemaContributors;
        this.configurations = configurations;
        this.schemaHandler = schemaHandler;
        this.definitionProviders = definitionProviders == null ? java.util.Collections.emptyList() : definitionProviders;
    }

    /**
     * Creates the schema.
     *
     * @param beanLocator The bean locator
     */
    @PostConstruct
    protected void createSchema(BeanLocator beanLocator) {
        RuntimeEntityRegistry runtimeEntityRegistry = beanLocator.getBean(RuntimeEntityRegistry.class);
        PropertyPlaceholderResolver placeholderResolver = beanLocator.getBean(Environment.class).getPlaceholderResolver();
        for (DataR2dbcConfiguration configuration : configurations) {

            SchemaGenerate schemaGenerate = configuration.getSchemaGenerate();
            if (schemaGenerate == SchemaGenerate.VALIDATE) {
                throw new IllegalStateException("Micronaut Data does not currently support validation of R2dbc data sources.");
            }
            if (schemaGenerate != null && schemaGenerate != SchemaGenerate.NONE) {
                List<String> packages = configuration.getPackages();

                Collection<BeanIntrospection<Object>> introspections;
                if (CollectionUtils.isNotEmpty(packages)) {
                    introspections = BeanIntrospector.SHARED.findIntrospections(MappedEntity.class, packages.toArray(new String[0]));
                } else {
                    introspections = BeanIntrospector.SHARED.findIntrospections(MappedEntity.class);
                }
                PersistentEntity[] entities = introspections.stream()
                        // filter out inner / internal / abstract(MappedSuperClass) classes
                        .filter(i -> !i.getBeanType().getName().contains("$"))
                        .filter(i -> !Modifier.isAbstract(i.getBeanType().getModifiers()))
                        .filter(i -> !i.hasAnnotation(JsonSubView.class))
                        .sorted(Comparator.comparing(i -> i.hasAnnotation(JsonView.class)))
                        .map(e -> runtimeEntityRegistry.getEntity(e.getBeanType())).toArray(PersistentEntity[]::new);
                String configuredVersion = configuration.getDialectOptions().getVersion();
                SchemaContributions configuredContributions = contributions(placeholderResolver, configuration, configuredVersion, entities);
                if (!configuredContributions.isEmpty()) {
                    // Every exit, cancellation included, closes the connection after the schema setting is restored:
                    // it may go back to a pool. The restore and the close run in one cleanup, in that order
                    AtomicReference<Mono<Void>> restore = new AtomicReference<>(Mono.empty());
                    Mono.usingWhen(
                        configuration.getConnectionFactory().create(),
                        connection -> Mono.defer(() -> generate(placeholderResolver, configuration, configuredVersion, configuredContributions, entities, connection, restore)),
                        connection -> restoreAndClose(connection, restore),
                        (connection, error) -> restoreAndClose(connection, restore),
                        connection -> restoreAndClose(connection, restore)
                    ).block();
                }
            }
        }
    }

    private Mono<Void> generate(PropertyPlaceholderResolver placeholderResolver,
                                DataR2dbcConfiguration configuration,
                                @Nullable String configuredVersion,
                                SchemaContributions configuredContributions,
                                PersistentEntity[] entities,
                                Connection connection,
                                AtomicReference<Mono<Void>> restore) {
        Dialect dialect = configuration.getDialect();
        String dialectVersion = configuration.getDialectOptions().resolveVersion(() -> detectVersion(connection, configuration.getName()));
        if (dialectVersion != null) {
            generatedDialectVersions.put(configuration.getName(), dialectVersion);
        }
        // The contributors see the version that was detected, as the tables do
        SchemaContributions contributions = Objects.equals(dialectVersion, configuredVersion)
            ? configuredContributions
            : contributions(placeholderResolver, configuration, dialectVersion, entities);
        generatedEntityContributors.put(configuration.getName(), contributions.entityContributors());
        PersistentEntity[] tableEntities = contributions.tableEntities();
        SqlQueryBuilder builder = new SqlQueryBuilder(dialect, dialectVersion);
        List<String> schemaNames = configuration.getSchemaGenerateNames();
        if (schemaNames != null && !schemaNames.isEmpty()) {
            return restoringSchemaSetting(connection, dialect, restore, Mono.defer(() -> {
                Mono<Void> result = Mono.empty();
                for (String schemaName : schemaNames) {
                    result = result.then(Mono.from(schemaHandler.createSchema(connection, dialect, schemaName)))
                        .then(Mono.from(schemaHandler.useSchema(connection, dialect, schemaName)))
                        .then(generate(connection, configuration, tableEntities, builder, contributions, placeholderResolver));
                }
                return result;
            }));
        }
        String schemaGenerateName = configuration.getSchemaGenerateName();
        if (schemaGenerateName != null) {
            return restoringSchemaSetting(connection, dialect, restore, Mono.defer(() ->
                Mono.from(schemaHandler.createSchema(connection, dialect, schemaGenerateName))
                    .then(Mono.from(schemaHandler.useSchema(connection, dialect, schemaGenerateName)))
                    .then(generate(connection, configuration, tableEntities, builder, contributions, placeholderResolver))
            ));
        }
        return restoringSchemaSetting(connection, dialect, restore, generate(connection, configuration, tableEntities, builder, contributions, placeholderResolver), false);
    }

    /**
     * The dialect version the schema of a data source was generated with: the detected one, when the generation
     * detected it, the configured one otherwise.
     *
     * @param configuration The configuration of the data source
     * @return The version, if any
     */
    @Nullable String generatedDialectVersion(DataR2dbcConfiguration configuration) {
        String generated = generatedDialectVersions.get(configuration.getName());
        return generated != null ? generated : configuration.getDialectOptions().getVersion();
    }

    /**
     * The schema contributor that selected each entity as the schema of a data source was generated.
     *
     * @param configuration The configuration of the data source
     * @return The class name of the contributor, by entity name, empty if the schema was not generated
     */
    Map<String, String> generatedEntityContributors(DataR2dbcConfiguration configuration) {
        return generatedEntityContributors.getOrDefault(configuration.getName(), Map.of());
    }

    private SchemaContributions contributions(PropertyPlaceholderResolver placeholderResolver,
                                              DataR2dbcConfiguration configuration,
                                              @Nullable String dialectVersion,
                                              PersistentEntity[] entities) {
        return resolvePlaceholders(placeholderResolver, SchemaContributions.of(schemaContributors, new SchemaContext(configuration.getName(),
            configuration.getDialect(), dialectVersion, configuration.getSchemaGenerate(), Arrays.asList(entities))));
    }

    /**
     * Resolves the placeholders of the contributed statements like JDBC schema generation, before a connection is
     * opened, so that a missing property fails the generation without a connection to close.
     */
    private static SchemaContributions resolvePlaceholders(PropertyPlaceholderResolver placeholderResolver, SchemaContributions contributions) {
        return new SchemaContributions(contributions.tableEntities(),
            resolvePlaceholders(placeholderResolver, contributions.dropStatements()),
            resolvePlaceholders(placeholderResolver, contributions.beforeTablesDropStatements()),
            resolvePlaceholders(placeholderResolver, contributions.beforeTablesStatements()),
            resolvePlaceholders(placeholderResolver, contributions.createStatements()),
            contributions.entityContributors());
    }

    private static List<String> resolvePlaceholders(PropertyPlaceholderResolver placeholderResolver, List<String> statements) {
        return statements.stream()
            .map(sql -> sql.contains(placeholderResolver.getPrefix()) ? placeholderResolver.resolveRequiredPlaceholders(sql) : sql)
            .toList();
    }

    static @Nullable String detectVersion(Connection connection, String dataSourceName) {
        String versionText;
        try {
            versionText = connection.getMetadata().getDatabaseVersion();
        } catch (RuntimeException e) {
            // Oracle R2DBC rethrows a SQLException of the JDBC metadata as an R2dbcException
            LOG.warn("Unable to detect the database version of datasource [{}]: schema generation uses no target version", dataSourceName, e);
            return null;
        }
        String version = SqlDialectOptionsConfiguration.parseMajorMinor(versionText);
        if (version == null) {
            LOG.warn("Unable to detect the database version of datasource [{}] from [{}]: schema generation uses no target version",
                dataSourceName, versionText);
        } else if (LOG.isInfoEnabled()) {
            LOG.info("Schema generation for datasource [{}] targets the detected database version {}", dataSourceName, version);
        }
        return version;
    }

    private Mono<Void> generate(Connection connection,
                                DataR2dbcConfiguration configuration,
                                PersistentEntity[] entities,
                                SqlQueryBuilder builder,
                                SchemaContributions contributions,
                                PropertyPlaceholderResolver placeholderResolver) {
        // Contributed objects over the tables, such as property graphs, are dropped before the tables, and objects the
        // tables use, such as domains, after them, so that both can be created again
        // The tables are dropped one by one even with batch generation, ignoring the failures: in a batch, a table that
        // doesn't exist yet would prevent the next tables from being dropped, and the creation would keep their old data
        Mono<Void> dropTables = entities.length > 0 && configuration.getSchemaGenerate() == SchemaGenerate.CREATE_DROP
            ? dropTablesOneByOne(connection, entities, builder, placeholderResolver)
            : Mono.empty();
        Mono<Void> createTables = entities.length > 0 ? createTables(connection, configuration, entities, builder, placeholderResolver) : Mono.empty();
        return executeDropStatements(connection, contributions.dropStatements())
            .then(dropTables)
            .thenMany(executeDropStatements(connection, contributions.beforeTablesDropStatements()))
            .thenMany(executeCreateStatements(connection, contributions.beforeTablesStatements()))
            .then(createTables)
            .thenMany(executeCreateStatements(connection, contributions.createStatements()))
            .then();
    }

    private Flux<Void> executeDropStatements(Connection connection, List<String> statements) {
        return Flux.fromIterable(statements)
            .concatMap(sql -> {
                if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                    DataSettings.QUERY_LOG.debug("Executing DROP statement: \n{}", sql);
                }
                return execute(connection, sql)
                    .onErrorResume(throwable -> {
                        // Contributed DROP statements tolerate missing objects, so a failure, such as a foreign key from another table, is a warning
                        if (LOG.isWarnEnabled()) {
                            LOG.warn("DROP Statement Unsuccessful: {}, {}", throwable.getMessage(), sql);
                        }
                        return Mono.empty();
                    });
            });
    }

    private Flux<Void> executeCreateStatements(Connection connection, List<String> statements) {
        return Flux.fromIterable(statements)
            .concatMap(sql -> {
                if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                    DataSettings.QUERY_LOG.debug("Executing CREATE statement: \n{}", sql);
                }
                return execute(connection, sql)
                    .onErrorResume(throwable -> {
                        if (LOG.isWarnEnabled()) {
                            LOG.warn("CREATE Statement Unsuccessful: {}, {}", throwable.getMessage(), sql);
                        }
                        return Mono.empty();
                    });
            });
    }

    private Mono<Void> createTables(Connection connection,
                                    DataR2dbcConfiguration configuration,
                                    PersistentEntity[] entities,
                                    SqlQueryBuilder builder,
                                    PropertyPlaceholderResolver placeholderResolver) {
        SqlSchemaCreateOptions createOptions = SqlSchemaCreateOptions.DEFAULT
            .withUniqueConstraints(configuration.isSchemaGenerateUniqueConstraints());
        // The placeholders of the generated statements (names, sequence references) are resolved like JDBC schema generation,
        // before choosing between the batch and the single statements
        List<String> createStatements = resolvePlaceholders(placeholderResolver, Arrays.asList(
            builder.buildCreateTableStatements(definitionProviders, entities, builder.getDialect(), createOptions)
        ));
        Flux<Void> createTablesFlow = Flux.fromIterable(createStatements)
                .concatMap(sql -> {
                    if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                        DataSettings.QUERY_LOG.debug("Creating Table: \n{}", sql);
                    }
                    // Only the executed statement is wrapped, so the logs show the DDL as it is
                    String statement = builder.getDialect() == Dialect.ORACLE ? executeImmediateDualityView(sql) : sql;
                    return execute(connection, statement)
                            .onErrorResume(throwable -> {
                                if (LOG.isWarnEnabled()) {
                                    LOG.warn("Unable to create table :{}, {}", throwable.getMessage(), sql);
                                    if (sql.contains("CTX_DDL.CREATE_POLICY")) {
                                        LOG.warn("The Oracle Text policy the search highlights use was not created: the datasource user needs the CTXAPP role or EXECUTE on CTXSYS.CTX_DDL");
                                    }
                                }
                                return Mono.empty();
                            });
                });
        // Oracle R2DBC doesn't execute several statements in one string
        if (configuration.getDialect().allowBatch() && configuration.getDialect() != Dialect.ORACLE && configuration.isBatchGenerate()) {
            return createTablesInBatch(connection, createStatements, createTablesFlow.then());
        }
        return createTablesFlow.then();
    }

    private Mono<Void> dropTablesOneByOne(Connection connection,
                                          PersistentEntity[] entities,
                                          SqlQueryBuilder builder,
                                          PropertyPlaceholderResolver placeholderResolver) {
        List<String> dropStatements = resolvePlaceholders(placeholderResolver, Arrays.stream(SqlSchemaUtils.orderForDrop(entities))
                .flatMap(entity -> Arrays.stream(builder.buildDropTableStatements(entity)))
                .toList());
        return Flux.fromIterable(dropStatements)
                .concatMap(sql -> {
                    if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                        DataSettings.QUERY_LOG.debug("Dropping Table: \n{}", sql);
                    }
                    return execute(connection, sql)
                            .onErrorResume(throwable -> Mono.empty());
                })
                .then();
    }

    private Mono<Void> createTablesInBatch(Connection connection,
                                           List<String> createStatements,
                                           Mono<Void> createTablesOneByOne) {
        return Mono.defer(() -> {
            // The same statements as without batch generation, which don't repeat a schema or a join table
            // shared by several entities. They are executed together: each one needs to be terminated
            String sql = createStatements.stream()
                .map(statement -> statement.endsWith(";") ? statement : statement + ";")
                .collect(Collectors.joining(System.lineSeparator()));
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Creating Tables: \n{}", sql);
            }
            return execute(connection, sql);
        }).onErrorResume(throwable -> {
            // For example a schema or a table that already exists: like without batch generation,
            // create the tables one by one, ignoring the statements that fail
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Batch create unsuccessful, creating the tables one by one: {}", throwable.getMessage());
            }
            return createTablesOneByOne;
        });
    }

    /**
     * Oracle R2DBC prepares every statement, and the Oracle driver finds bind markers in duality views whose sub-views
     * have generated fields with function calls (ORA-17041). The DDL is passed to {@code EXECUTE IMMEDIATE} in string
     * literals instead, and the driver doesn't look for bind markers inside string literals. A PL/SQL string literal is
     * limited to 32,767 bytes, so the DDL is appended to a {@code CLOB} in literals of at most
     * {@value #DDL_LITERAL_LENGTH} characters: up to 3 bytes each in AL32UTF8, twice that with every quote doubled.
     *
     * @param sql The CREATE statement
     * @return The statement to execute
     */
    static String executeImmediateDualityView(String sql) {
        if (!sql.startsWith("CREATE OR REPLACE JSON RELATIONAL DUALITY VIEW")) {
            return sql;
        }
        StringBuilder block = new StringBuilder("DECLARE ddl CLOB; BEGIN");
        int start = 0;
        while (start < sql.length()) {
            int end = Math.min(start + DDL_LITERAL_LENGTH, sql.length());
            if (end < sql.length() && Character.isHighSurrogate(sql.charAt(end - 1))) {
                end--;
            }
            // Quotes are doubled after splitting, so that a doubled quote is never split
            block.append(start == 0 ? " ddl := '" : " ddl := ddl || '")
                .append(sql.substring(start, end).replace("'", "''"))
                .append("';");
            start = end;
        }
        return block.append(" EXECUTE IMMEDIATE ddl; END;").toString();
    }

    /**
     * Runs a generation that switches the connection to the generated schemas, after it holds the restore of the schema
     * the connection used before, for the cleanup of the connection.
     *
     * @param connection The connection
     * @param dialect    The dialect
     * @param restore    The holder of the restore that the cleanup of the connection runs before it closes it
     * @param generation The generation
     * @return The publisher
     */
    private Mono<Void> restoringSchemaSetting(Connection connection, Dialect dialect, AtomicReference<Mono<Void>> restore, Mono<Void> generation) {
        return restoringSchemaSetting(connection, dialect, restore, generation, true);
    }

    /**
     * Runs a generation, after it holds the restore of the schema the connection used before, for the cleanup of the
     * connection, which runs it on every exit before it closes the connection: the connection may go back to a pool.
     * The schema handler restores the schema setting it read; if it doesn't read it, the generator switches an Oracle
     * session back to its schema itself, as it did before the schema handlers restored it.
     *
     * @param connection     The connection
     * @param dialect        The dialect
     * @param restoreHolder  The holder of the restore that the cleanup of the connection runs before it closes it
     * @param generation     The generation
     * @param switchesSchema Whether the generation switches the connection to the generated schemas
     * @return The publisher
     */
    private Mono<Void> restoringSchemaSetting(Connection connection, Dialect dialect, AtomicReference<Mono<Void>> restoreHolder,
                                              Mono<Void> generation, boolean switchesSchema) {
        Mono<Mono<Void>> handlerRestore = switchesSchema
            ? Mono.defer(() -> Mono.from(schemaHandler.readSchemaSetting(connection, dialect)))
                .map(setting -> Mono.defer(() -> Mono.from(schemaHandler.restoreSchemaSetting(connection, dialect, setting))))
            : Mono.empty();
        Mono<Mono<Void>> restore = handlerRestore
            .switchIfEmpty(dialect == Dialect.ORACLE ? oracleSchemaRestore(connection) : Mono.empty())
            .defaultIfEmpty(Mono.empty());
        return restore.doOnNext(restoreHolder::set).then(generation);
    }

    /**
     * Restores the schema setting of a connection, then closes it, also when the restore fails.
     *
     * @param connection The connection
     * @param restore    The holder of the restore
     * @return The publisher
     */
    private static Mono<Void> restoreAndClose(Connection connection, AtomicReference<Mono<Void>> restore) {
        Mono<Void> close = Mono.defer(() -> Mono.from(connection.close()));
        return Mono.defer(() -> restore.getAndSet(Mono.empty()))
            .onErrorResume(error -> close.then(Mono.error(error)))
            .then(close);
    }

    private static Mono<Mono<Void>> oracleSchemaRestore(Connection connection) {
        return Mono.defer(() -> Flux.from(connection.createStatement("SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL").execute())
                .flatMap(result -> result.map((row, metadata) -> Optional.ofNullable(row.get(0, String.class))))
                .collectList())
            .flatMap(values -> values.isEmpty() ? Mono.empty() : Mono.justOrEmpty(values.get(0)))
            .map(schema -> Mono.defer(() -> Flux.from(connection.createStatement(SchemaNameUtils.ORACLE_RESTORE_CURRENT_SCHEMA)
                    .bind(0, schema)
                    .execute())
                .flatMap(result -> Flux.from(result.getRowsUpdated()))
                .then()));
    }

    private Mono<Void> execute(Connection connection, String sql) {
        return Flux.from(connection.createStatement(sql).execute())
                .flatMap(result -> Flux.from(result.getRowsUpdated()))
                .collectList()
                .then();
    }
}
