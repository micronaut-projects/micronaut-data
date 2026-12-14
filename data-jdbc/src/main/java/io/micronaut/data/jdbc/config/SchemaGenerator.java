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
package io.micronaut.data.jdbc.config;

import io.micronaut.context.BeanLocator;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.Environment;
import io.micronaut.context.env.PropertyPlaceholderResolver;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.context.exceptions.NoSuchBeanException;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.annotation.JsonSubView;
import io.micronaut.data.annotation.JsonView;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.jdbc.operations.JdbcSchemaHandler;
import io.micronaut.data.jdbc.notification.postgres.PostgresNotificationSchemaGenerator;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.builder.sql.SqlSchemaCreateOptions;
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils;
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationResult;
import io.micronaut.data.model.query.builder.sql.validation.SqlJsonViewValidator;
import io.micronaut.data.model.query.builder.sql.validation.SqlTableMappingValidator;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.model.schema.sql.SqlColumnMapping;
import io.micronaut.data.model.schema.sql.SqlJsonViewMapping;
import io.micronaut.data.model.schema.sql.SqlTableMapping;
import io.micronaut.data.model.schema.sql.metadata.SqlJsonViewMetadata;
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata;
import io.micronaut.data.runtime.config.DataSettings;
import io.micronaut.data.runtime.config.SchemaGenerate;
import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils;
import io.micronaut.data.runtime.schema.SchemaContext;
import io.micronaut.data.runtime.schema.SchemaContributions;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.lang.reflect.Modifier;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Schema generator used for testing purposes.
 */
@Context
@Internal
public class SchemaGenerator {

    private static final Logger LOG = LoggerFactory.getLogger(SchemaGenerator.class);

    private final List<DataJdbcConfiguration> configurations;
    private final JdbcSchemaHandler schemaHandler;
    private final Map<Dialect, SqlTableMappingValidator> dialectSqlTableMappingValidatorMap;
    private final PropertyPlaceholderResolver propertyPlaceholderResolver;
    private final List<DefinitionProvider> definitionProviders;
    private final List<JdbcSchemaContributor> schemaContributors;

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
     * Constructors a schema generator for the given configurations.
     *
     * @param configurations              The configurations
     * @param schemaHandler               The schema handler
     * @param sqlTableMappingValidators   The list of {@link SqlTableMappingValidator} instances
     * @param environment                 The environment
     * @param definitionProviders         Providers of vendor-specific SQL definitions (columns and indexes) used during schema generation
     */
    public SchemaGenerator(List<DataJdbcConfiguration> configurations,
                           JdbcSchemaHandler schemaHandler,
                           List<SqlTableMappingValidator> sqlTableMappingValidators,
                           Environment environment,
                           List<DefinitionProvider> definitionProviders) {
        this(configurations, schemaHandler, sqlTableMappingValidators, environment, definitionProviders, List.of());
    }

    /**
     * Constructors a schema generator for the given configurations.
     *
     * @param configurations              The configurations
     * @param schemaHandler               The schema handler
     * @param sqlTableMappingValidators   The list of {@link SqlTableMappingValidator} instances
     * @param environment                 The environment
     * @param definitionProviders         Providers of vendor-specific SQL definitions (columns and indexes) used during schema generation
     * @param schemaContributors          Contributors that generate the schema of some entities, such as the tables and property graphs of graph entities
     * @since 5.3.0
     */
    @Inject
    public SchemaGenerator(List<DataJdbcConfiguration> configurations,
                           JdbcSchemaHandler schemaHandler,
                           List<SqlTableMappingValidator> sqlTableMappingValidators,
                           Environment environment,
                           List<DefinitionProvider> definitionProviders,
                           List<JdbcSchemaContributor> schemaContributors) {
        this.schemaContributors = schemaContributors == null ? Collections.emptyList() : schemaContributors;
        this.configurations = configurations == null ? Collections.emptyList() : configurations;
        this.schemaHandler = schemaHandler;
        this.propertyPlaceholderResolver = environment.getPlaceholderResolver();
        this.dialectSqlTableMappingValidatorMap = CollectionUtils.newHashMap(sqlTableMappingValidators.size());
        for (SqlTableMappingValidator sqlTableMappingValidator : sqlTableMappingValidators) {
            Dialect dialect = sqlTableMappingValidator.getSupportedDialect();
            if (dialectSqlTableMappingValidatorMap.containsKey(dialect)) {
                throw new IllegalStateException("More than one SqlTableMappingValidator is declared for dialect " + dialect);
            }
            dialectSqlTableMappingValidatorMap.put(dialect, sqlTableMappingValidator);
        }
        this.definitionProviders = definitionProviders == null ? Collections.emptyList() : definitionProviders;
    }

    /**
     * Initializes or validates the schema for the configuration.
     *
     * @param beanLocator The bean locator
     */
    @PostConstruct
    public void createOrValidateSchema(BeanLocator beanLocator) {
        RuntimeEntityRegistry runtimeEntityRegistry = beanLocator.getBean(RuntimeEntityRegistry.class);
        for (DataJdbcConfiguration configuration : configurations) {
            boolean enabled = configuration.isEnabled();
            SchemaGenerate schemaGenerate = configuration.getSchemaGenerate();
            if (!enabled || schemaGenerate == null || schemaGenerate == SchemaGenerate.NONE) {
                if (!enabled && LOG.isDebugEnabled()) {
                    LOG.debug("The datasource [{}] is disabled, skipping schema generator.", configuration.getName());
                }
                continue;
            }
            PersistentEntity[] entities = findEntities(configuration, runtimeEntityRegistry);
            SchemaContributions contributions = contributions(configuration, configuration.getDialectOptions().getVersion(), entities);
            if (!contributions.isEmpty()) {
                createOrValidateSchema(beanLocator, configuration, entities, contributions);
            }
        }
    }

    private static PersistentEntity[] findEntities(DataJdbcConfiguration configuration, RuntimeEntityRegistry runtimeEntityRegistry) {
        List<String> packages = configuration.getPackages();
        Collection<BeanIntrospection<Object>> introspections;
        if (CollectionUtils.isNotEmpty(packages)) {
            introspections = BeanIntrospector.SHARED.findIntrospections(MappedEntity.class, packages.toArray(new String[0]));
        } else {
            introspections = BeanIntrospector.SHARED.findIntrospections(MappedEntity.class);
        }
        return introspections.stream()
            // filter out inner / internal / abstract(MappedSuperClass) classes
            .filter(i -> !i.getBeanType().getName().contains("$"))
            .filter(i -> !Modifier.isAbstract(i.getBeanType().getModifiers()))
            .filter(i -> !i.hasAnnotation(JsonSubView.class))
            .sorted(Comparator.comparing(i -> i.hasAnnotation(JsonView.class)))
            .map(beanIntrospection -> runtimeEntityRegistry.getEntity(beanIntrospection.getBeanType()))
            .toArray(PersistentEntity[]::new);
    }

    /**
     * The dialect version the schema of a data source was generated with: the detected one, when the generation
     * detected it, the configured one otherwise.
     *
     * @param configuration The configuration of the data source
     * @return The version, if any
     */
    @Nullable String generatedDialectVersion(DataJdbcConfiguration configuration) {
        String generated = generatedDialectVersions.get(configuration.getName());
        return generated != null ? generated : configuration.getDialectOptions().getVersion();
    }

    /**
     * The schema contributor that selected each entity as the schema of a data source was generated.
     *
     * @param configuration The configuration of the data source
     * @return The class name of the contributor, by entity name, empty if the schema was not generated
     */
    Map<String, String> generatedEntityContributors(DataJdbcConfiguration configuration) {
        return generatedEntityContributors.getOrDefault(configuration.getName(), Map.of());
    }

    private SchemaContributions contributions(DataJdbcConfiguration configuration, @Nullable String dialectVersion, PersistentEntity[] entities) {
        return SchemaContributions.of(schemaContributors, new SchemaContext(configuration.getName(), configuration.getDialect(),
            dialectVersion, configuration.getSchemaGenerate(), Arrays.asList(entities)));
    }

    private void createOrValidateSchema(BeanLocator beanLocator,
                                        DataJdbcConfiguration configuration,
                                        PersistentEntity[] allEntities,
                                        SchemaContributions configuredContributions) {
        String name = configuration.getName();
        try {
            DataSource dataSource = DelegatingDataSource.unwrapDataSource(beanLocator.getBean(DataSource.class, Qualifiers.byName(name)));
            try (Connection connection = dataSource.getConnection()) {
                String dialectVersion = configuration.getDialectOptions().resolveVersion(() -> detectVersion(connection, name));
                if (dialectVersion != null) {
                    generatedDialectVersions.put(name, dialectVersion);
                }
                // The contributors see the version that was detected, as the tables do
                SchemaContributions contributions = Objects.equals(dialectVersion, configuration.getDialectOptions().getVersion())
                    ? configuredContributions
                    : contributions(configuration, dialectVersion, allEntities);
                generatedEntityContributors.put(name, contributions.entityContributors());
                PersistentEntity[] entities = contributions.tableEntities();
                createOrValidateSchemas(beanLocator, connection, configuration, dialectVersion, entities, contributions);
            } catch (SQLException e) {
                throw new DataAccessException("Unable to create database schema: " + e.getMessage(), e);
            }
        } catch (NoSuchBeanException e) {
            throw new ConfigurationException("No DataSource configured for setting [" + DataJdbcConfiguration.PREFIX + name + "]. Ensure the DataSource is configured correctly and try again.", e);
        }
    }

    /**
     * Generates or validates the schemas, and switches the connection back to the schema it used before: it is returned to the pool.
     */
    private void createOrValidateSchemas(BeanLocator beanLocator,
                                         Connection connection,
                                         DataJdbcConfiguration configuration,
                                         @Nullable String dialectVersion,
                                         PersistentEntity[] entities,
                                         SchemaContributions contributions) throws SQLException {
        Dialect dialect = configuration.getDialect();
        List<String> schemaNames = configuration.getSchemaGenerateNames();
        boolean switchesSchema = CollectionUtils.isNotEmpty(schemaNames) || configuration.getSchemaGenerateName() != null;
        String previousSchemaSetting = switchesSchema ? schemaHandler.readSchemaSetting(connection, dialect) : null;
        // A schema handler that doesn't read the schema setting: the generator switches an Oracle session back
        // to its schema itself, as it did before the schema handlers restored it
        String originalOracleSchema = previousSchemaSetting == null && dialect == Dialect.ORACLE ? connection.getSchema() : null;
        try {
            if (CollectionUtils.isNotEmpty(schemaNames)) {
                for (String schemaName : schemaNames) {
                    createOrValidateSchema(beanLocator, connection, configuration, dialectVersion, schemaName, entities, contributions);
                }
            } else {
                createOrValidateSchema(beanLocator, connection, configuration, dialectVersion, configuration.getSchemaGenerateName(), entities, contributions);
            }
        } finally {
            if (previousSchemaSetting != null) {
                schemaHandler.restoreSchemaSetting(connection, dialect, previousSchemaSetting);
            } else if (originalOracleSchema != null) {
                restoreOracleSchema(connection, originalOracleSchema);
            }
        }
    }

    private void createOrValidateSchema(BeanLocator beanLocator,
                                        Connection connection,
                                        DataJdbcConfiguration configuration,
                                        @Nullable String dialectVersion,
                                        @Nullable String schemaName,
                                        PersistentEntity[] entities,
                                        SchemaContributions contributions) throws SQLException {
        SchemaGenerate schemaGenerate = configuration.getSchemaGenerate();
        Dialect dialect = configuration.getDialect();
        if (schemaName != null) {
            if (schemaGenerate != SchemaGenerate.VALIDATE) {
                schemaHandler.createSchema(connection, dialect, schemaName);
            }
            schemaHandler.useSchema(connection, dialect, schemaName);
        }
        if (schemaGenerate == SchemaGenerate.VALIDATE) {
            validate(connection, configuration, dialectVersion, entities);
        } else {
            generate(connection, configuration, dialectVersion, propertyPlaceholderResolver, entities, contributions);
            generateNotifications(beanLocator, connection, configuration, entities);
        }
    }

    private void generate(Connection connection,
                          DataJdbcConfiguration configuration,
                          @Nullable String dialectVersion,
                          PropertyPlaceholderResolver propertyPlaceholderResolver,
                          PersistentEntity[] entities,
                          SchemaContributions contributions) throws SQLException {
        // Contributed objects over the tables, such as property graphs, are dropped before the tables, and objects the
        // tables use, such as domains, after them, so that both can be created again
        executeContributed(connection, propertyPlaceholderResolver, contributions.dropStatements(), "DROP");
        if (entities.length > 0 && configuration.getSchemaGenerate() == SchemaGenerate.CREATE_DROP) {
            dropTables(connection, configuration, dialectVersion, propertyPlaceholderResolver, entities);
        }
        executeContributed(connection, propertyPlaceholderResolver, contributions.beforeTablesDropStatements(), "DROP");
        executeContributed(connection, propertyPlaceholderResolver, contributions.beforeTablesStatements(), "CREATE");
        if (entities.length > 0) {
            createTables(connection, configuration, dialectVersion, propertyPlaceholderResolver, entities);
        }
        executeContributed(connection, propertyPlaceholderResolver, contributions.createStatements(), "CREATE");
    }

    /**
     * Runs the statements of a schema contributor. Contributed DROP statements tolerate missing objects,
     * so a failed DROP, such as one blocked by a foreign key from another table, is logged as a warning like a failed CREATE.
     */
    private static void executeContributed(Connection connection,
                                           PropertyPlaceholderResolver propertyPlaceholderResolver,
                                           List<String> statements,
                                           String kind) {
        for (String statement : statements) {
            String sql = resolveSql(propertyPlaceholderResolver, statement);
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Executing {} statement: \n{}", kind, sql);
            }
            // Not prepared, like the tables: a driver could take text in the DDL for bind markers
            try (Statement jdbcStatement = connection.createStatement()) {
                jdbcStatement.execute(sql);
            } catch (SQLException e) {
                if (DataSettings.QUERY_LOG.isWarnEnabled()) {
                    // As for the tables, a failure is a warning and the generation carries on
                    DataSettings.QUERY_LOG.warn("{} Statement Unsuccessful: {}, {}", kind, e.getMessage(), sql);
                }
            }
        }
    }

    private static @Nullable String detectVersion(Connection connection, String dataSourceName) {
        try {
            DatabaseMetaData metadata = connection.getMetaData();
            String version = metadata.getDatabaseMajorVersion() + "." + metadata.getDatabaseMinorVersion();
            if (LOG.isInfoEnabled()) {
                LOG.info("Schema generation for datasource [{}] targets the detected database version {}", dataSourceName, version);
            }
            return version;
        } catch (SQLException e) {
            LOG.warn("Unable to detect the database version of datasource [{}]: schema generation uses no target version", dataSourceName, e);
            return null;
        }
    }

    private static void restoreOracleSchema(Connection connection, String schema) throws SQLException {
        try (CallableStatement statement = connection.prepareCall(SchemaNameUtils.ORACLE_RESTORE_CURRENT_SCHEMA)) {
            statement.setString(1, schema);
            statement.execute();
        }
    }

    private static boolean isBatch(DataJdbcConfiguration configuration) {
        Dialect dialect = configuration.getDialect();
        // Oracle JDBC doesn't execute several statements in one string
        return dialect.allowBatch() && dialect != Dialect.ORACLE && configuration.isBatchGenerate();
    }

    private static void dropTables(Connection connection,
                                   DataJdbcConfiguration configuration,
                                   @Nullable String dialectVersion,
                                   PropertyPlaceholderResolver propertyPlaceholderResolver,
                                   PersistentEntity[] entities) {
        SqlQueryBuilder builder = new SqlQueryBuilder(configuration.getDialect(), dialectVersion);
        if (isBatch(configuration)) {
            dropQuietly(connection, propertyPlaceholderResolver, "Dropping Tables", builder.buildBatchDropTableStatement(entities));
            return;
        }
        for (PersistentEntity entity : SqlSchemaUtils.orderForDrop(entities)) {
            dropQuietly(connection, propertyPlaceholderResolver, "Dropping Table", builder.buildDropTableStatements(entity));
        }
    }

    /**
     * Runs drop statements in order, stopping at the first that fails, which is traced: the tables may not exist yet.
     */
    private static void dropQuietly(Connection connection,
                                    PropertyPlaceholderResolver propertyPlaceholderResolver,
                                    String message,
                                    String... statements) {
        try {
            for (String statement : statements) {
                String sql = resolveSql(propertyPlaceholderResolver, statement);
                if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                    DataSettings.QUERY_LOG.debug("{}: \n{}", message, sql);
                }
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.executeUpdate();
                }
            }
        } catch (SQLException e) {
            if (DataSettings.QUERY_LOG.isTraceEnabled()) {
                DataSettings.QUERY_LOG.trace("Drop Unsuccessful: " + e.getMessage());
            }
        }
    }

    /**
     * Installs opt-in PostgreSQL notification objects after table creation and before listener registration.
     */
    private static void generateNotifications(BeanLocator beanLocator, Connection connection,
                                              DataJdbcConfiguration configuration, PersistentEntity[] entities) throws SQLException {
        if (configuration.getDialect() == Dialect.POSTGRES) {
            Optional<PostgresNotificationSchemaGenerator> generator = beanLocator.findBean(PostgresNotificationSchemaGenerator.class);
            if (generator.isPresent()) {
                generator.get().generate(connection, configuration, entities);
            }
        }
    }

    private void createTables(Connection connection,
                              DataJdbcConfiguration configuration,
                              @Nullable String dialectVersion,
                              PropertyPlaceholderResolver propertyPlaceholderResolver,
                              PersistentEntity[] entities) throws SQLException {
        Dialect dialect = configuration.getDialect();
        SqlQueryBuilder builder = new SqlQueryBuilder(dialect, dialectVersion);
        if (isBatch(configuration)) {
            SqlSchemaCreateOptions createOptions = SqlSchemaCreateOptions.DEFAULT
                .withUniqueConstraints(configuration.isSchemaGenerateUniqueConstraints());
            String sql = resolveSql(propertyPlaceholderResolver, builder.buildBatchCreateTableStatement(definitionProviders, createOptions, entities));
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Creating Tables: \n{}", sql);
            }
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.executeUpdate();
            } catch (SQLException e) {
                // for example a search extension the datasource user cannot create: create the tables one by one,
                // tolerating only the optional search DDL, and fail as before when a table still cannot be created
                if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                    DataSettings.QUERY_LOG.debug("Batch create unsuccessful, creating tables one by one: {}", e.getMessage());
                }
                List<SQLException> failures = executeCreateOneByOne(connection, builder, dialect, propertyPlaceholderResolver, entities, createOptions);
                if (!failures.isEmpty()) {
                    failures.forEach(e::addSuppressed);
                    throw e;
                }
            }
            return;
        }
        SqlSchemaCreateOptions createOptions = SqlSchemaCreateOptions.DEFAULT
            .withUniqueConstraints(configuration.isSchemaGenerateUniqueConstraints());
        executeCreateOneByOne(connection, builder, dialect, propertyPlaceholderResolver, entities, createOptions);
    }

    /**
     * Executes the create statements one by one, logging the ones that fail.
     *
     * @return The failures of the statements that are not search DDL, which the search features can do without
     */
    private List<SQLException> executeCreateOneByOne(Connection connection,
                                                     SqlQueryBuilder builder,
                                                     Dialect dialect,
                                                     PropertyPlaceholderResolver propertyPlaceholderResolver,
                                                     PersistentEntity[] entities,
                                                     SqlSchemaCreateOptions createOptions) {
        Set<String> searchStatements = searchStatements(builder, propertyPlaceholderResolver, entities);
        List<SQLException> failures = new ArrayList<>();
        String[] sql = builder.buildCreateTableStatements(definitionProviders, entities, dialect, createOptions);
        for (String stmt : sql) {
            stmt = resolveSql(propertyPlaceholderResolver, stmt);
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Executing CREATE statement: \n{}", stmt);
            }
            try {
                // DDL has no parameters, a plain statement avoids the driver parsing it for bind markers,
                // which the Oracle driver gets wrong for some duality view definitions
                try (Statement s = connection.createStatement()) {
                    s.execute(stmt);
                }
            } catch (SQLException e) {
                if (!searchStatements.contains(stmt)) {
                    failures.add(e);
                }
                logCreateFailure(stmt, e);
            }
        }
        return failures;
    }

    /** The search DDL of the searchable entities, which schema generation may fail to run with a warning only. */
    private Set<String> searchStatements(SqlQueryBuilder builder, PropertyPlaceholderResolver propertyPlaceholderResolver, PersistentEntity[] entities) {
        Set<String> statements = new HashSet<>();
        for (PersistentEntity entity : entities) {
            if (entity.getAnnotationMetadata().hasAnnotation(Searchable.class)) {
                for (String statement : builder.buildCreateSearchIndexStatements(entity, definitionProviders)) {
                    statements.add(resolveSql(propertyPlaceholderResolver, statement));
                }
            }
        }
        return statements;
    }

    private static void logCreateFailure(String statement, SQLException e) {
        if (DataSettings.QUERY_LOG.isWarnEnabled()) {
            DataSettings.QUERY_LOG.warn("CREATE Statement Unsuccessful: " + e.getMessage());
            if (statement.contains("CTX_DDL.CREATE_POLICY")) {
                // otherwise nothing says so until the first highlight fails with DRG-10502
                DataSettings.QUERY_LOG.warn("The Oracle Text policy the search highlights use was not created: the datasource user needs the CTXAPP role or EXECUTE on CTXSYS.CTX_DDL");
            }
        }
    }

    @SuppressWarnings("java:S3776")
    private void validate(Connection connection,
                          DataJdbcConfiguration configuration,
                          @Nullable String dialectVersion,
                          PersistentEntity[] entities) throws SQLException {
        Dialect dialect = configuration.getDialect();
        SqlDialectOptions dialectOptions = SqlDialectOptions.of(dialect, dialectVersion);
        SqlTableMappingValidator sqlTableMappingValidator = dialectSqlTableMappingValidatorMap.get(dialect);
        if (sqlTableMappingValidator == null) {
            throw new IllegalStateException("There is no supported SqlTableMappingValidator for dialect " + dialect);
        }
        SchemaValidationResult result = new SchemaValidationResult();
        JdbcSchemaMetadataReader metadataReader = new JdbcSchemaMetadataReader(connection, dialect,
            JdbcSchemaMetadataReader.MetadataQueries.of(sqlTableMappingValidator));
        // Tables grouped by the schema as stored in the database (empty for the connection default schema)
        // The table mappings with their names as declared, before the placeholders are resolved, by the resolved table mappings
        Map<SqlTableMapping, SqlTableMapping> declaredSqlTableMappings = new IdentityHashMap<>();
        Map<String, Map<String, SqlTableMapping>> sqlTableMappingsBySchema = getSqlTableMappingsBySchema(entities, dialect, metadataReader,
            declaredSqlTableMappings, configuration.isSchemaGenerateUniqueConstraints());

        for (Map.Entry<String, Map<String, SqlTableMapping>> schemaEntry : sqlTableMappingsBySchema.entrySet()) {
            Map<String, SqlTableMapping> sqlTableMappings = schemaEntry.getValue();
            // The indexes are only read when some are validated
            boolean readIndexes = sqlTableMappings.values().stream().anyMatch(mapping -> !mapping.indexes().isEmpty()
                || (configuration.isSchemaGenerateUniqueConstraints() && !mapping.uniqueConstraints().isEmpty()));
            JdbcSchemaMetadataReader.SchemaTables schemaTables = metadataReader.readTables(
                StringUtils.isNotEmpty(schemaEntry.getKey()) ? schemaEntry.getKey() : null, sqlTableMappings.keySet(), readIndexes);
            String columnTypeDefinitionsQuery = sqlTableMappingValidator.getColumnTypeDefinitionsQuery();
            if (columnTypeDefinitionsQuery != null && sqlTableMappings.values().stream().anyMatch(SchemaGenerator::hasDefinedColumns)) {
                // Needed to verify the type arguments of columns with a definition, like the vector dimension
                metadataReader.readColumnTypeDefinitions(columnTypeDefinitionsQuery, schemaTables);
            }
            // The sequences are resolved by reference when supported, otherwise the sequence names of the schema are read once
            String sequenceReferenceQuery = sqlTableMappingValidator.getSequenceReferenceQuery();
            Set<String> sequenceNames = sequenceReferenceQuery == null
                && sqlTableMappings.values().stream().anyMatch(mapping -> requiresSequence(mapping, dialect))
                ? readSequenceNames(metadataReader, sqlTableMappingValidator, schemaTables.schema(), result) : null;
            for (Map.Entry<String, SqlTableMapping> sqlTableMappingEntry : sqlTableMappings.entrySet()) {
                SqlTableMapping sqlTableMapping = sqlTableMappingEntry.getValue();
                SqlTableMetadata dbSqlTableMetadata = schemaTables.tables().get(sqlTableMappingEntry.getKey());
                if (dbSqlTableMetadata == null) {
                    // The schema as mapped by the table, the tables of a group can map it differently (quoted Foo and unquoted foo)
                    String schema = sqlTableMapping.schema();
                    String tableName = StringUtils.isNotEmpty(schema) ? schema + "." + sqlTableMapping.name() : sqlTableMapping.name();
                    result.addError("Expected table [" + tableName + "] not found");
                    continue;
                }
                sqlTableMappingValidator.validateTable(sqlTableMapping, dbSqlTableMetadata, dialectOptions, result);
                if (configuration.isSchemaGenerateUniqueConstraints()) {
                    sqlTableMappingValidator.validateUniqueConstraints(sqlTableMapping, dbSqlTableMetadata, result);
                }
                validateSequences(sqlTableMappingValidator, metadataReader, declaredSqlTableMappings.getOrDefault(sqlTableMapping, sqlTableMapping),
                    sqlTableMapping, sequenceNames, dialectOptions, result);
            }
        }
        validateJsonViews(metadataReader, entities, dialect, result);
        List<String> warnings = result.getWarnings();
        if (!warnings.isEmpty() && LOG.isWarnEnabled()) {
            String separator = System.lineSeparator() + " - ";
            LOG.warn("Schema validation of datasource [{}] found {} warning(s):{}{}", configuration.getName(), warnings.size(),
                separator, String.join(separator, warnings));
        }
        result.throwIfErrors();
    }

    /**
     * Validates the sequences of a table that requires some, by reference when the validator supports it, otherwise by name.
     *
     * @param declaredSqlTableMapping The table mapping with the names as declared, before the placeholders are resolved
     * @param sqlTableMapping The table mapping with the resolved names
     * @param sequenceNames The sequence names of the schema, read when the sequences are not validated by reference
     */
    private void validateSequences(SqlTableMappingValidator sqlTableMappingValidator,
                                   JdbcSchemaMetadataReader metadataReader,
                                   SqlTableMapping declaredSqlTableMapping,
                                   SqlTableMapping sqlTableMapping,
                                   @Nullable Set<String> sequenceNames,
                                   SqlDialectOptions dialectOptions,
                                   SchemaValidationResult result) {
        if (!requiresSequence(sqlTableMapping, dialectOptions.dialect())) {
            return;
        }
        String sequenceReferenceQuery = sqlTableMappingValidator.getSequenceReferenceQuery();
        if (sequenceReferenceQuery != null) {
            // The references are rendered from the declared names like in the generated SQL, then resolved
            sqlTableMappingValidator.validateSequenceReferences(declaredSqlTableMapping,
                name -> resolveSql(propertyPlaceholderResolver, name),
                reference -> sequenceReferenceExists(metadataReader, sequenceReferenceQuery, reference, result), dialectOptions, result);
        } else if (sequenceNames != null) {
            sqlTableMappingValidator.validateSequences(sqlTableMapping, sequenceNames, metadataReader.identifierMatcher(),
                dialectOptions, result);
        }
    }

    /**
     * Validates the Oracle JSON relational duality views of the {@link JsonView} entities.
     * JSON views are only supported (created) for Oracle, they are skipped for the other dialects.
     */
    private void validateJsonViews(JdbcSchemaMetadataReader metadataReader,
                                   PersistentEntity[] entities,
                                   Dialect dialect,
                                   SchemaValidationResult result) {
        if (dialect != Dialect.ORACLE) {
            // JSON views are only created for Oracle
            return;
        }
        List<SqlJsonViewMapping> jsonViewMappings = new ArrayList<>();
        for (PersistentEntity entity : entities) {
            if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
                SqlJsonViewMapping jsonViewMapping = SqlSchemaUtils.getSqlJsonViewMapping(entity);
                if (jsonViewMapping != null) {
                    // Resolved like the placeholders of the SQL creating the view
                    jsonViewMappings.add(jsonViewMapping.withNames(name -> resolveSql(propertyPlaceholderResolver, name)));
                }
            }
        }
        if (jsonViewMappings.isEmpty()) {
            return;
        }
        // The JSON view is created with an unescaped schema name
        Map<String, List<SqlJsonViewMapping>> jsonViewMappingsBySchema = jsonViewMappings.stream()
            .collect(Collectors.groupingBy(mapping -> schemaKey(metadataReader, mapping.schema(), false), LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<String, List<SqlJsonViewMapping>> schemaEntry : jsonViewMappingsBySchema.entrySet()) {
            List<SqlJsonViewMapping> schemaJsonViewMappings = schemaEntry.getValue();
            String schema = schemaJsonViewMappings.getFirst().schema();
            Map<String, SqlJsonViewMetadata> jsonViews;
            try {
                jsonViews = metadataReader.readJsonDualityViews(StringUtils.isNotEmpty(schemaEntry.getKey()) ? schemaEntry.getKey() : null);
            } catch (SQLException e) {
                result.addWarning("Unable to read the JSON views of schema [" + schema + "], the JSON views are not validated: " + e.getMessage());
                continue;
            }
            for (SqlJsonViewMapping jsonViewMapping : schemaJsonViewMappings) {
                SqlJsonViewValidator.validate(jsonViewMapping, jsonViews.get(jsonViewMapping.name().toLowerCase(Locale.ENGLISH)), result);
            }
        }
    }

    private Map<String, Map<String, SqlTableMapping>> getSqlTableMappingsBySchema(PersistentEntity[] entities,
                                                                                  Dialect dialect,
                                                                                  JdbcSchemaMetadataReader metadataReader,
                                                                                  Map<SqlTableMapping, SqlTableMapping> declaredSqlTableMappings,
                                                                                  boolean uniqueConstraints) {
        // Get all tables for all entities and remove (de-duplicate) if there is SqlTableMapping created from the entity
        // that represents join and ad-hoc SqlTableMapping for the same entity based on relation mappings (to be removed/skipped)
        // The schema and the table name are kept apart, a quoted name can contain the separator (schema "a.b" and table "c",
        // or schema "a" and table "b.c")
        Map<List<String>, SqlTableMapping> sqlTableMappingByTableName = CollectionUtils.newLinkedHashMap(entities.length);
        for (PersistentEntity entity : entities) {
            if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
                continue;
            }
            List<SqlTableMapping> sqlTableMappings = SqlSchemaUtils.getSqlTableMappings(definitionProviders, entity, dialect);
            for (SqlTableMapping mapping : sqlTableMappings) {
                SqlTableMapping declaredMapping = declaredMapping(mapping, uniqueConstraints);
                SqlTableMapping sqlTableMapping = resolvePlaceholders(declaredMapping);
                declaredSqlTableMappings.put(sqlTableMapping, declaredMapping);
                addTableMapping(sqlTableMappingByTableName, sqlTableMapping, metadataReader);
            }
        }
        return sqlTableMappingByTableName.values().stream()
            .collect(Collectors.groupingBy(sqlTableMapping -> schemaKey(metadataReader, sqlTableMapping.schema(), sqlTableMapping.escape()), LinkedHashMap::new,
                Collectors.toMap(sqlTableMapping -> metadataReader.identifierMatcher().mappedTableKey(sqlTableMapping.name(), sqlTableMapping.escape()), sqlTableMapping -> sqlTableMapping,
                    (first, second) -> first, LinkedHashMap::new)));
    }

    /**
     * The unique constraints are only created and validated with schema-generate-unique-constraints, their names are
     * not resolved without it, like the schema creation skips them. The creation merges a unique constraint into a
     * declared index on the same columns, the validation checks the declared index and the unique constraint apart,
     * a schema can satisfy each with a different index. A merged unique constraint is validated with the name of the
     * index, the creation discards its own name.
     *
     * @return The table mapping to validate, with the names as declared
     */
    private static SqlTableMapping declaredMapping(SqlTableMapping mapping, boolean uniqueConstraints) {
        if (!uniqueConstraints) {
            return withoutUniqueConstraints(mapping);
        }
        SqlSchemaUtils.checkShardedUniqueIndexes(SqlSchemaUtils.withUniqueConstraintIndexes(mapping));
        return SqlSchemaUtils.withMergedUniqueConstraintNames(mapping);
    }

    /**
     * Adds the table mapping by its schema and table name. An ad-hoc join table created from the relation mappings of
     * an entity, not an actual entity, gives way to the table mapping of an entity with the same name.
     */
    private static void addTableMapping(Map<List<String>, SqlTableMapping> sqlTableMappingByTableName,
                                        SqlTableMapping sqlTableMapping,
                                        JdbcSchemaMetadataReader metadataReader) {
        List<String> key = List.of(schemaKey(metadataReader, sqlTableMapping.schema(), sqlTableMapping.escape()),
            metadataReader.identifierMatcher().mappedTableKey(sqlTableMapping.name(), sqlTableMapping.escape()));
        SqlTableMapping existingSqlTableMapping = sqlTableMappingByTableName.get(key);
        if (existingSqlTableMapping != null && existingSqlTableMapping.type() == SqlTableMapping.TableType.JOIN) {
            // Remove ad-hoc join table created from one of the entities relation mappings and not an actual entity
            sqlTableMappingByTableName.remove(key);
        } else if (existingSqlTableMapping != null && sqlTableMapping.type() == SqlTableMapping.TableType.JOIN) {
            // Skip this table mapping ad-hoc join table created from one of the entities relation mappings and not an actual entity
            return;
        }
        sqlTableMappingByTableName.put(key, sqlTableMapping);
    }

    /**
     * Resolves the property placeholders of all the names (like {@code @MappedEntity("${prefix}entity")},
     * {@code @MappedProperty("${column}")} or {@code @GeneratedValue(ref = "${sequence}")}), the same way as in the SQL
     * executed by the schema generation and the queries.
     */
    private SqlTableMapping resolvePlaceholders(SqlTableMapping sqlTableMapping) {
        return sqlTableMapping.withNames(name -> resolveSql(propertyPlaceholderResolver, name));
    }

    private static SqlTableMapping withoutUniqueConstraints(SqlTableMapping mapping) {
        if (mapping.uniqueConstraints().isEmpty()) {
            return mapping;
        }
        return new SqlTableMapping(mapping.schema(), mapping.name(), mapping.escape(), mapping.type(), mapping.primaryKeyColumns(),
            mapping.columns(), mapping.sequences(), mapping.indexes(), mapping.auxiliaryStatements(), List.of(), mapping.distribution());
    }

    /**
     * @return The lower case sequence names or null if the sequences cannot be read
     */
    private static @Nullable Set<String> readSequenceNames(JdbcSchemaMetadataReader metadataReader,
                                                           SqlTableMappingValidator sqlTableMappingValidator,
                                                           @Nullable String schema,
                                                           SchemaValidationResult result) {
        String query = sqlTableMappingValidator.getSequenceNamesQuery();
        if (query == null) {
            return null;
        }
        try {
            return metadataReader.readSequenceNames(query, schema);
        } catch (SQLException e) {
            result.addWarning("Unable to read the sequences of schema [" + schema + "], the sequences are not validated: " + e.getMessage());
            return null;
        }
    }

    private static boolean requiresSequence(SqlTableMapping sqlTableMapping, Dialect dialect) {
        return sqlTableMapping.sequences().stream().anyMatch(sequence -> SqlSchemaUtils.requiresSequence(sequence, dialect));
    }

    /**
     * @return Whether the sequence reference resolves to an existing sequence, true if the sequence cannot be read
     */
    private static boolean sequenceReferenceExists(JdbcSchemaMetadataReader metadataReader,
                                                   String query,
                                                   String reference,
                                                   SchemaValidationResult result) {
        try {
            return metadataReader.sequenceReferenceExists(query, reference);
        } catch (SQLException e) {
            result.addWarning("Unable to read the sequence [" + reference + "], the sequence is not validated: " + e.getMessage());
            return true;
        }
    }

    private static boolean hasDefinedColumns(SqlTableMapping sqlTableMapping) {
        List<SqlColumnMapping> primaryKeyColumns = sqlTableMapping.primaryKeyColumns() == null ? List.of() : sqlTableMapping.primaryKeyColumns();
        return Stream.concat(primaryKeyColumns.stream(), sqlTableMapping.columns().stream())
            .anyMatch(column -> StringUtils.isNotEmpty(column.getDefinition()));
    }

    /**
     * The schema as stored in the database, resolved the same way as the generated SQL refers to it.
     */
    private static String schemaKey(JdbcSchemaMetadataReader metadataReader, @Nullable String schema, boolean escape) {
        String resolvedSchema = metadataReader.resolveSchema(schema, escape);
        return resolvedSchema == null ? "" : resolvedSchema;
    }

    /**
     * Resolves property placeholder values if there are any.
     *
     * @param propertyPlaceholderResolver The property placeholder resolver
     * @param sql The SQL to resolve placeholder properties if there are any
     * @return The resulting SQL with resolved properties if there were any
     */
    private static String resolveSql(PropertyPlaceholderResolver propertyPlaceholderResolver, String sql) {
        if (sql.contains(propertyPlaceholderResolver.getPrefix())) {
            return propertyPlaceholderResolver.resolveRequiredPlaceholders(sql);
        }
        return sql;
    }
}
