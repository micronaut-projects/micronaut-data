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

import io.micronaut.context.annotation.ConfigurationBuilder;
import io.micronaut.context.annotation.EachProperty;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.NextMajorVersion;
import io.micronaut.data.annotation.Fetch;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import io.micronaut.core.naming.Named;
import io.micronaut.core.util.Toggleable;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.runtime.config.SchemaGenerate;
import io.micronaut.data.runtime.config.SqlDialectOptionsConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration for Data JDBC.
 *
 * @author graemerocher
 * @since 1.0.0
 */
@EachProperty(value = DataJdbcConfiguration.PREFIX, primary = "default")
public class DataJdbcConfiguration implements Named, Toggleable {
    /**
     * The prefix to use.
     */
    public static final String PREFIX = "datasources";

    /**
     * The default value for {@link #isReadOnlyConnectionPerOperation()}.
     */
    public static final boolean DEFAULT_READ_ONLY_CONNECTION_PER_OPERATION = false;

    private SchemaGenerate schemaGenerate = SchemaGenerate.NONE;
    private boolean batchGenerate = false;
    private boolean schemaGenerateUniqueConstraints = false;
    private Dialect dialect = Dialect.ANSI;
    @ConfigurationBuilder(prefixes = "set", configurationPrefix = "dialect-options")
    private DialectOptionsConfiguration dialectOptions = new DialectOptionsConfiguration();
    private List<String> packages = new ArrayList<>(3);
    private final String name;
    @Nullable
    private String schemaGenerateName;
    @Nullable
    private List<String> schemaGenerateNames;

    /**
     * If true, {@link javax.sql.DataSource#getConnection()} will be used in try-resource block for the operation.
     */
    private boolean allowConnectionPerOperation = true;
    /**
     * If true, a connection opened for a single read operation is switched to read-only.
     */
    private boolean readOnlyConnectionPerOperation = DEFAULT_READ_ONLY_CONNECTION_PER_OPERATION;
    private boolean enabled = true;

    /**
     * Fail on multiple results for findOne.
     */
    @NextMajorVersion("Make the default")
    private boolean uniqueResultOnFindOne;

    @NonNull
    private Integer defaultFetchSize = Fetch.DEFAULT_FETCH_SIZE;

    @Nullable
    private Integer findAllFetchSize;

    /**
     * The configuration.
     * @param name The configuration name
     */
    public DataJdbcConfiguration(@Parameter String name) {
        this.name = name;
    }

    /**
     * @return The schema generation strategy.
     */
    public SchemaGenerate getSchemaGenerate() {
        return schemaGenerate;
    }

    /**
     * Sets the schema generation strategy.
     * @param schemaGenerate The schema generation strategy.
     */
    public void setSchemaGenerate(SchemaGenerate schemaGenerate) {
        if (schemaGenerate != null) {
            this.schemaGenerate = schemaGenerate;
        }
    }

    /**
     * @return Whether to generate tables in batch.
     */
    public boolean isBatchGenerate() {
        return batchGenerate;
    }

    /**
     * Whether to drop and create the tables with a single statement containing all the DDL statements.
     * It requires a driver that executes several statements in one string and is ignored for Oracle.
     *
     * @param batchGenerate Whether to generate tables in batch.
     */
    public void setBatchGenerate(boolean batchGenerate) {
        this.batchGenerate = batchGenerate;
    }

    /**
     * @return Whether the schema generation creates the JPA unique constraints and whether the schema validation checks them.
     * @since 5.3.0
     */
    public boolean isSchemaGenerateUniqueConstraints() {
        return schemaGenerateUniqueConstraints;
    }

    /**
     * Sets whether the schema generation ({@link SchemaGenerate#CREATE} and {@link SchemaGenerate#CREATE_DROP}) creates
     * unique indexes for the JPA unique constraints ({@code @Column(unique = true)} and {@code @Table(uniqueConstraints = ...)})
     * and whether the schema validation ({@link SchemaGenerate#VALIDATE}) reports missing unique constraints. Default value is false.
     *
     * @param schemaGenerateUniqueConstraints Whether to generate unique constraints
     * @since 5.3.0
     */
    public void setSchemaGenerateUniqueConstraints(boolean schemaGenerateUniqueConstraints) {
        this.schemaGenerateUniqueConstraints = schemaGenerateUniqueConstraints;
    }

    /**
     * @return The packages to include use for the purposes of schema generation.
     */
    public List<String> getPackages() {
        return packages;
    }

    /**
     * Sets the packages to include use for the purposes of schema generation.
     *
     * @param packages The packages
     */
    public void setPackages(List<String> packages) {
        if (packages != null) {
            this.packages = packages;
        }
    }

    /**
     * @return The dialect to use.
     */
    public Dialect getDialect() {
        return dialect;
    }

    /**
     * Sets the dialect.
     * @param dialect The dialect
     */
    public void setDialect(Dialect dialect) {
        this.dialect = dialect;
    }

    /**
     * @return The dialect options.
     */
    public DialectOptionsConfiguration getDialectOptions() {
        return dialectOptions;
    }

    /**
     * @param dialectOptions The dialect options.
     */
    public void setDialectOptions(@Nullable DialectOptionsConfiguration dialectOptions) {
        if (dialectOptions != null) {
            this.dialectOptions = dialectOptions;
        }
    }

    @NonNull
    @Override
    public String getName() {
        return name;
    }

    /**
     * @return true if property is set
     */
    public boolean isAllowConnectionPerOperation() {
        return allowConnectionPerOperation;
    }

    /**
     * @param allowConnectionPerOperation The property
     */
    public void setAllowConnectionPerOperation(boolean allowConnectionPerOperation) {
        this.allowConnectionPerOperation = allowConnectionPerOperation;
    }

    /**
     * Whether a connection opened for a single read operation (outside of a transaction or a connection scope)
     * is switched to read-only with {@link java.sql.Connection#setReadOnly(boolean)} and restored afterwards.
     * Disabled by default: some drivers (for example, MySQL Connector/J) send extra database round trips
     * for reading and toggling the read-only flag, which can dominate the cost of a simple query.
     *
     * @return true if the read-only flag should be applied
     * @since 5.3.0
     */
    public boolean isReadOnlyConnectionPerOperation() {
        return readOnlyConnectionPerOperation;
    }

    /**
     * Sets whether a connection opened for a single read operation is switched to read-only. Default value ({@value #DEFAULT_READ_ONLY_CONNECTION_PER_OPERATION}).
     *
     * @param readOnlyConnectionPerOperation The property
     * @since 5.3.0
     */
    public void setReadOnlyConnectionPerOperation(boolean readOnlyConnectionPerOperation) {
        this.readOnlyConnectionPerOperation = readOnlyConnectionPerOperation;
    }

    /**
     * @return The schema name that should be used for generating
     */
    @Nullable
    public String getSchemaGenerateName() {
        return schemaGenerateName;
    }

    /**
     * The schema the tables are generated in. Only the generation uses it: the connection is switched back to its
     * schema afterwards, so the repositories use the generated tables only when the entities name the schema
     * ({@code @MappedEntity(schema = ...)}) or the data source uses it as its default schema.
     *
     * @param schemaGenerateName The schema name that should be used for generating
     */
    public void setSchemaGenerateName(@Nullable String schemaGenerateName) {
        this.schemaGenerateName = schemaGenerateName;
    }

    /**
     * @return The schema names that should be used for generating
     */
    @Nullable
    public List<String> getSchemaGenerateNames() {
        return schemaGenerateNames;
    }

    /**
     * @param schemaGenerateNames The schema names that should be used for generating
     */
    public void setSchemaGenerateNames(@Nullable List<String> schemaGenerateNames) {
        this.schemaGenerateNames = schemaGenerateNames;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Sets an indicator telling whether data source is enabled.
     * @param enabled an indicator telling whether data source is enabled
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * @return Is unique result required on find one
     */
    public boolean isUniqueResultOnFindOne() {
        return uniqueResultOnFindOne;
    }

    /**
     * @param uniqueResultOnFindOne Is unique result required on find one
     */
    public void setUniqueResultOnFindOne(boolean uniqueResultOnFindOne) {
        this.uniqueResultOnFindOne = uniqueResultOnFindOne;
    }

    /**
     * Gets the default fetch size for the JDBC driver. The fetch size is a hint to the JDBC driver
     * as to the number of rows that should be fetched from the database when more rows are needed.
     * If not set, the JDBC driver's default fetch size will be used.
     * Used in streaming operations.
     *
     * @return the default fetch size
     */
    public @NonNull Integer getDefaultFetchSize() {
        return defaultFetchSize;
    }

    /**
     * Sets the default fetch size for the JDBC driver. The fetch size is a hint to the JDBC driver
     * as to the number of rows that should be fetched from the database when more rows are needed.
     * If set to null, the JDBC driver's default fetch size will be used.
     * Used in streaming operations.
     *
     * @param defaultFetchSize the default fetch size
     */
    public void setDefaultFetchSize(@NonNull Integer defaultFetchSize) {
        this.defaultFetchSize = defaultFetchSize;
    }

    /**
     * Gets the fetch size for the JDBC driver used by queries that read all their results at once,
     * such as a repository method returning a list or a page. If not set, the JDBC driver's default
     * fetch size is used.
     *
     * @return the fetch size, or {@code null} if not set
     * @since 5.3.0
     */
    public @Nullable Integer getFindAllFetchSize() {
        return findAllFetchSize;
    }

    /**
     * Sets the fetch size for the JDBC driver used by queries that read all their results at once,
     * such as a repository method returning a list or a page. If not set, the JDBC driver's default
     * fetch size is used.
     *
     * @param findAllFetchSize the fetch size, or {@code null} to use the JDBC driver's default
     * @since 5.3.0
     */
    public void setFindAllFetchSize(@Nullable Integer findAllFetchSize) {
        this.findAllFetchSize = findAllFetchSize;
    }

    /**
     * SQL dialect options for JDBC schema generation.
     */
    public static final class DialectOptionsConfiguration extends SqlDialectOptionsConfiguration {

        private boolean validateVersion = true;

        /**
         * @return Whether JDBC should validate generated SQL target versions against the connected server version.
         * @since 5.2
         */
        public boolean isValidateVersion() {
            return validateVersion;
        }

        /**
         * @param validateVersion Whether JDBC should validate generated SQL target versions against the connected server version.
         * @since 5.2
         */
        public void setValidateVersion(boolean validateVersion) {
            this.validateVersion = validateVersion;
        }
    }
}
