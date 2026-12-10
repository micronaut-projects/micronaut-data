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
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationException;
import io.micronaut.data.jdbc.operations.JdbcSchemaHandler;
import io.micronaut.data.jdbc.notification.postgres.PostgresNotificationSchemaGenerator;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.query.builder.sql.IdentifierNamingStrategy;
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import jakarta.inject.Inject;
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils;
import io.micronaut.data.model.query.builder.sql.validation.SqlTableMappingValidator;
import io.micronaut.data.model.runtime.convert.DefinitionProvider;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.schema.sql.SqlTableMapping;
import io.micronaut.data.model.schema.sql.metadata.SqlColumnMetadata;
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata;
import io.micronaut.data.runtime.config.DataSettings;
import io.micronaut.data.runtime.config.SchemaGenerate;
import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils;
import io.micronaut.data.runtime.schema.SchemaContext;
import io.micronaut.data.runtime.schema.SchemaContributions;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource;

import jakarta.annotation.PostConstruct;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.lang.reflect.Modifier;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.Comparator;

/**
 * Schema generator used for testing purposes.
 */
@Context
@Internal
public class SchemaGenerator {

    private static final String MATCH_ALL = "%";

    private static final Logger LOG = LoggerFactory.getLogger(SchemaGenerator.class);

    private final List<DataJdbcConfiguration> configurations;
    private final JdbcSchemaHandler schemaHandler;
    private final Map<Dialect, SqlTableMappingValidator> dialectSqlTableMappingValidatorMap;
    private final PropertyPlaceholderResolver propertyPlaceholderResolver;
    private final List<DefinitionProvider> definitionProviders;
    private final List<JdbcSchemaContributor> schemaContributors;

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
                // The contributors see the version that was detected, as the tables do
                SchemaContributions contributions = Objects.equals(dialectVersion, configuration.getDialectOptions().getVersion())
                    ? configuredContributions
                    : contributions(configuration, dialectVersion, allEntities);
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
            validate(connection, configuration, dialectVersion, entities, dialectSqlTableMappingValidatorMap, definitionProviders);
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
            String sql = resolveSql(propertyPlaceholderResolver, builder.buildBatchCreateTableStatement(definitionProviders, entities));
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
                List<SQLException> failures = executeCreateOneByOne(connection, builder, dialect, propertyPlaceholderResolver, entities);
                if (!failures.isEmpty()) {
                    failures.forEach(e::addSuppressed);
                    throw e;
                }
            }
            return;
        }
        executeCreateOneByOne(connection, builder, dialect, propertyPlaceholderResolver, entities);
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
                                                     PersistentEntity[] entities) {
        Set<String> searchStatements = searchStatements(builder, propertyPlaceholderResolver, entities);
        List<SQLException> failures = new ArrayList<>();
        String[] sql = builder.buildCreateTableStatements(definitionProviders, entities, dialect);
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
    private static void validate(Connection connection,
                                 DataJdbcConfiguration configuration,
                                 @Nullable String dialectVersion,
                                 PersistentEntity[] entities,
                                 Map<Dialect, SqlTableMappingValidator> dialectSqlTableMappingValidatorMap,
                                 List<DefinitionProvider> definitionProviders) throws SQLException {
        Dialect dialect = configuration.getDialect();
        SqlDialectOptions dialectOptions = SqlDialectOptions.of(dialect, dialectVersion);
        SqlTableMappingValidator sqlTableMappingValidator = dialectSqlTableMappingValidatorMap.get(dialect);
        if (sqlTableMappingValidator == null) {
            throw new IllegalStateException("There is no supported SqlTableMappingValidator for dialect " + dialect);
        }
        // Get all tables for all entities and remove (de-duplicate) if there is SqlTableMapping created from the entity
        // that represents join and ad-hoc SqlTableMapping for the same entity based on relation mappings (to be removed/skipped)
        Map<String, SqlTableMapping> sqlTableMappingByTableName = CollectionUtils.newLinkedHashMap(entities.length);
        for (PersistentEntity entity : entities) {
            if (entity.getAnnotationMetadata().hasAnnotation(JsonView.class)) {
                continue;
            }
            List<SqlTableMapping> sqlTableMappings = SqlSchemaUtils.getSqlTableMappings(definitionProviders, entity, dialect);
            for (SqlTableMapping sqlTableMapping : sqlTableMappings) {
                String tableName = sqlTableMapping.name();
                String tableNameLowerCase = tableName.toLowerCase();
                if (sqlTableMappingByTableName.containsKey(tableNameLowerCase)) {
                    SqlTableMapping existingSqlTableMapping = sqlTableMappingByTableName.get(tableNameLowerCase);
                    if (existingSqlTableMapping.type() == SqlTableMapping.TableType.JOIN) {
                        // Remove ad-hoc join table created from one of the entities relation mappings and not an actual entity
                        sqlTableMappingByTableName.remove(tableNameLowerCase);
                    } else if (sqlTableMapping.type() == SqlTableMapping.TableType.JOIN) {
                        // Skip this table mapping ad-hoc join table created from one of the entities relation mappings and not an actual entity
                        continue;
                    }
                }
                sqlTableMappingByTableName.put(tableNameLowerCase, sqlTableMapping);
            }
        }

        Map<String, SqlTableMetadata> dbSqlTableMetadataMap = getDbSqlTableMetadataList(connection, sqlTableMappingByTableName.keySet());
        for (Map.Entry<String, SqlTableMapping> sqlTableMappingEntry : sqlTableMappingByTableName.entrySet()) {
            String tableNameLowerCase = sqlTableMappingEntry.getKey();
            SqlTableMapping sqlTableMapping = sqlTableMappingEntry.getValue();
            SqlTableMetadata dbSqlTableMetadata = dbSqlTableMetadataMap.get(tableNameLowerCase);
            if (dbSqlTableMetadata == null) {
                throw new SchemaValidationException("Schema validation failed. Expected table [" + sqlTableMapping.name() + "] not found");
            }
            sqlTableMappingValidator.validateTable(sqlTableMapping, dbSqlTableMetadata, dialectOptions);
        }
    }

    private static Map<String, SqlTableMetadata> getDbSqlTableMetadataList(Connection connection,
                                                                           Set<String> wantedTableNames) throws SQLException {
        Map<String, SqlTableMetadata> sqlTableMetadataList = CollectionUtils.newHashMap(50);
        String catalog = connection.getCatalog();
        String schema = connection.getSchema();
        String[] tableTypes = { SqlSchemaUtils.TABLE_TYPE };
        DatabaseMetaData metaData = connection.getMetaData();
        IdentifierNamingStrategy namingStrategy = getIdentifierNamingStrategy(metaData);
        catalog = namingStrategy.apply(catalog);
        schema = namingStrategy.apply(schema);
        // Some dialects won't support both catalog and schema
        // Get tables
        ResultSet tablesResultSet = metaData.getTables(catalog, schema, MATCH_ALL, tableTypes);
        while (tablesResultSet.next()) {
            String tableName = tablesResultSet.getString(SqlSchemaUtils.TABLE_NAME_COLUMN);
            String tableNameLowerCase = tableName.toLowerCase();
            if (!wantedTableNames.contains(tableNameLowerCase)) {
                // Skip table that does not have entity mapped
                continue;
            }
            String tableCatalog = tablesResultSet.getString(SqlSchemaUtils.TABLE_CATALOG_COLUMN);
            String tableSchema = tablesResultSet.getString(SqlSchemaUtils.TABLE_SCHEMA_COLUMN);
            SqlTableMetadata sqlTableMetadata = new SqlTableMetadata(tableCatalog, tableSchema, tableName);
            sqlTableMetadataList.put(tableNameLowerCase, sqlTableMetadata);
        }
        // Get columns
        populateSqlColumnMetadata(metaData, catalog, schema, sqlTableMetadataList);
        return sqlTableMetadataList;
    }

    private static void populateSqlColumnMetadata(DatabaseMetaData metaData, String catalog, String schema,
                                           Map<String, SqlTableMetadata> sqlTableMetadataMap) throws SQLException {
        ResultSet columnsResultSet = metaData.getColumns(catalog, schema, null, MATCH_ALL);
        SqlTableMetadata sqlTableMetadata = null;
        String currentTableName = StringUtils.EMPTY_STRING;
        while (columnsResultSet.next()) {
            String tableName = columnsResultSet.getString(SqlSchemaUtils.TABLE_NAME_COLUMN).toLowerCase();
            if (!sqlTableMetadataMap.containsKey(tableName)) {
                // No need to populate columns for the table which does not have mapped entity
                continue;
            }
            if (!currentTableName.equals(tableName)) {
                currentTableName = tableName;
                sqlTableMetadata = sqlTableMetadataMap.get(currentTableName);
            }
            if (sqlTableMetadata != null) {
                addExtractedColumnInformation(sqlTableMetadata, columnsResultSet);
            }
        }
    }

    private static void addExtractedColumnInformation(SqlTableMetadata sqlTableMetadata, ResultSet columnsResultSet) throws SQLException {
        String columnName = columnsResultSet.getString(SqlSchemaUtils.COLUMN_NAME_COLUMN);
        int columnType = columnsResultSet.getInt(SqlSchemaUtils.DATA_TYPE_COLUMN);
        String typeName = columnsResultSet.getString(SqlSchemaUtils.TYPE_NAME_COLUMN);
        int columnSize = columnsResultSet.getInt(SqlSchemaUtils.COLUMN_SIZE_COLUMN);
        // the number of fractional digits. Null is returned for data types where DECIMAL_DIGITS is not applicable.
        int decimalDigits = columnsResultSet.getInt(SqlSchemaUtils.DECIMAL_DIGITS_COLUMN);
        int nullable = columnsResultSet.getInt(SqlSchemaUtils.NULLABLE_COLUMN);
        sqlTableMetadata.addColumn(new SqlColumnMetadata(columnName, columnType, typeName,
            columnSize, decimalDigits, nullable == 1));
    }

    private static IdentifierNamingStrategy getIdentifierNamingStrategy(DatabaseMetaData metaData) throws SQLException {
        if (metaData.storesUpperCaseIdentifiers()) {
            return IdentifierNamingStrategy.UPPER;
        }
        if (metaData.storesLowerCaseIdentifiers()) {
            return IdentifierNamingStrategy.LOWER;
        }
        // default MIXED
        return IdentifierNamingStrategy.MIXED;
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
