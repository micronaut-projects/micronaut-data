/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.data.jdbc.search;

import io.micronaut.context.BeanLocator;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Experimental;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.jdbc.config.DataJdbcConfiguration;
import io.micronaut.data.model.PersistentEntity;
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder;
import io.micronaut.data.model.query.builder.sql.TextSearchDialect;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.search.SearchCapability;
import io.micronaut.data.runtime.config.DataSettings;
import io.micronaut.data.runtime.search.SearchCapabilities;
import io.micronaut.data.runtime.search.SearchIndexOperations;
import io.micronaut.inject.qualifiers.Qualifiers;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

import javax.sql.DataSource;

/**
 * {@link SearchIndexOperations} of a JDBC datasource: runs the full-text search index DDL the
 * {@link SqlQueryBuilder} renders for the datasource's dialect. As {@link SearchCapabilities} it reports the
 * features of the dialect that the database can serve: on PostgreSQL, {@link SearchCapability#FUZZY} only once
 * the {@code pg_trgm} extension is installed. A requirement that is found is remembered; one that is missing is
 * checked again once {@value #MISSING_CAPABILITY_RECHECK_SECONDS} seconds have passed, so installing it later is
 * noticed without every search reaching the database. A disabled datasource reports no capabilities and its
 * index operations do nothing, as schema generation skips it too.
 *
 * @since 5.3.0
 */
@Experimental
@EachBean(DataJdbcConfiguration.class)
public class JdbcSearchIndexOperations implements SearchIndexOperations, SearchCapabilities {

    /** How long a capability whose database requirement is missing is reported missing before it is checked again. */
    public static final long MISSING_CAPABILITY_RECHECK_SECONDS = 30;
    private static final long MISSING_CAPABILITY_RECHECK_NANOS = TimeUnit.SECONDS.toNanos(MISSING_CAPABILITY_RECHECK_SECONDS);
    // CREATE [UNIQUE | SEARCH] INDEX [IF NOT EXISTS] <name>
    private static final String CREATE_INDEX_PREFIX = "^CREATE\\s+(?:UNIQUE\\s+|SEARCH\\s+)?INDEX\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?";

    private final DataJdbcConfiguration configuration;
    private final BeanLocator beanLocator;
    private final RuntimeEntityRegistry runtimeEntityRegistry;
    private final SqlQueryBuilder queryBuilder;
    @Nullable
    private final TextSearchDialect textSearchDialect;
    // the capabilities whose database requirement was found
    private final Set<String> verified = ConcurrentHashMap.newKeySet();
    // the capabilities whose requirement was missing, with the System.nanoTime() of their next check
    private final Map<String, Long> missingUntil = new ConcurrentHashMap<>();
    private final LongSupplier nanoTime;

    /**
     * @param configuration The datasource configuration
     * @param beanLocator The bean locator, to find the datasource
     * @param runtimeEntityRegistry The entity registry
     */
    public JdbcSearchIndexOperations(@Parameter DataJdbcConfiguration configuration,
                                     BeanLocator beanLocator,
                                     RuntimeEntityRegistry runtimeEntityRegistry) {
        this(configuration, beanLocator, runtimeEntityRegistry, System::nanoTime);
    }

    /**
     * @param configuration The datasource configuration
     * @param beanLocator The bean locator, to find the datasource
     * @param runtimeEntityRegistry The entity registry
     * @param nanoTime The clock of the capability rechecks
     */
    JdbcSearchIndexOperations(DataJdbcConfiguration configuration,
                              BeanLocator beanLocator,
                              RuntimeEntityRegistry runtimeEntityRegistry,
                              LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.configuration = configuration;
        this.beanLocator = beanLocator;
        this.runtimeEntityRegistry = runtimeEntityRegistry;
        this.queryBuilder = new SqlQueryBuilder(configuration.getDialect());
        this.textSearchDialect = TextSearchDialect.forDialect(configuration.getDialect());
    }

    @Override
    public Set<SearchCapability> getSearchCapabilities(Class<?> entityType) {
        if (textSearchDialect == null || !configuration.isEnabled()
            || !runtimeEntityRegistry.getEntity(entityType).getAnnotationMetadata().hasAnnotation(Searchable.class)) {
            return Set.of();
        }
        Set<SearchCapability> capabilities = textSearchDialect.capabilities();
        Set<SearchCapability> available = null;
        String declaredSchema = runtimeEntityRegistry.getEntity(entityType).getAnnotationMetadata().stringValue(MappedEntity.class, "schema").orElse(null);
        for (SearchCapability capability : capabilities) {
            if (!availableInDatabase(textSearchDialect, capability, declaredSchema)) {
                if (available == null) {
                    available = EnumSet.copyOf(capabilities);
                }
                available.remove(capability);
            }
        }
        return available == null ? capabilities : available;
    }

    private boolean availableInDatabase(TextSearchDialect dialect, SearchCapability capability, @Nullable String schema) {
        String query = dialect.capabilityCheckQuery(capability, schema);
        if (query == null || verified.contains(query)) {
            return true;
        }
        Long recheck = missingUntil.get(query);
        if (recheck != null && nanoTime.getAsLong() - recheck < 0) {
            return false;
        }
        boolean available = checkInDatabase(capability, query);
        if (available) {
            verified.add(query);
            missingUntil.remove(query);
        } else {
            missingUntil.put(query, nanoTime.getAsLong() + MISSING_CAPABILITY_RECHECK_NANOS);
        }
        return available;
    }

    private boolean checkInDatabase(SearchCapability capability, String query) {
        Connection connection;
        try {
            connection = dataSource().getConnection();
        } catch (SQLException e) {
            // an unreachable database says nothing about the capability: fail rather than report it missing
            throw new DataAccessException("Cannot check the search capability " + capability + ": " + e.getMessage(), e);
        }
        try (connection;
             PreparedStatement ps = connection.prepareStatement(query);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getLong(1) > 0;
        } catch (SQLException e) {
            if (!isMissingObject(e)) {
                throw new DataAccessException("Cannot check the search capability " + capability + ": " + e.getMessage(), e);
            }
            // a database whose dictionary view does not exist or cannot be read, such as one without Oracle Text,
            // lacks the capability
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Search capability {} is not available, its check failed: {}", capability, e.getMessage());
            }
            return false;
        }
    }

    /**
     * Whether the check failed because the queried view does not exist or cannot be accessed: the SQL state
     * class 42, syntax error or access rule violation, which covers ORA-00942 ({@code 42000}), an undefined
     * table on PostgreSQL ({@code 42P01}) and an unknown table on H2 ({@code 42S02}).
     */
    private static boolean isMissingObject(SQLException e) {
        String state = e.getSQLState();
        return state != null && state.startsWith("42");
    }

    @Override
    public boolean exists(Class<?> entityType) {
        if (textSearchDialect == null || !configuration.isEnabled()) {
            return false;
        }
        List<String> names = searchIndexNames(entityType);
        if (names.isEmpty() || textSearchDialect.searchIndexExistsQuery(schema(entityType)) == null) {
            return false;
        }
        try (Connection connection = dataSource().getConnection()) {
            return existingIndexes(connection, textSearchDialect, entityType, names).size() == names.size();
        } catch (SQLException e) {
            throw readFailure(entityType, e);
        }
    }

    @Override
    public void create(Class<?> entityType) {
        if (textSearchDialect == null || !configuration.isEnabled()) {
            return;
        }
        List<String> names = searchIndexNames(entityType);
        try (Connection connection = dataSource().getConnection()) {
            Set<String> existing = existingIndexes(connection, textSearchDialect, entityType, names);
            if (!names.isEmpty() && existing.size() == names.size()) {
                return;
            }
            // an index created earlier, for example before a failure, is kept, so the others can be added
            List<Pattern> created = existing.stream().map(name -> Pattern.compile(CREATE_INDEX_PREFIX + Pattern.quote(name) + "\\s")).toList();
            List<String> statements = new ArrayList<>();
            for (String statement : queryBuilder.buildCreateSearchIndexStatements(entity(entityType))) {
                if (created.stream().noneMatch(p -> p.matcher(statement).find())) {
                    statements.add(statement);
                }
            }
            execute(connection, entityType, statements);
        } catch (SQLException e) {
            throw readFailure(entityType, e);
        }
    }

    @Override
    public void drop(Class<?> entityType) {
        if (textSearchDialect == null || !configuration.isEnabled()) {
            return;
        }
        List<String> names = searchIndexNames(entityType);
        String schema = schema(entityType);
        try (Connection connection = dataSource().getConnection()) {
            // only the indexes that exist are dropped, as Oracle has no DROP INDEX IF EXISTS before 23ai
            Set<String> existing = textSearchDialect.searchIndexExistsQuery(schema) == null
                ? new LinkedHashSet<>(names)
                : existingIndexes(connection, textSearchDialect, entityType, names);
            List<String> statements = new ArrayList<>();
            for (String name : names) {
                if (existing.contains(name)) {
                    statements.add(textSearchDialect.buildDropSearchIndex(name, schema));
                }
            }
            execute(connection, entityType, statements);
        } catch (SQLException e) {
            throw readFailure(entityType, e);
        }
    }

    /**
     * @return The names among the given ones of the indexes that exist, read with one prepared query
     */
    private Set<String> existingIndexes(Connection connection, TextSearchDialect dialect, Class<?> entityType, List<String> names) throws SQLException {
        Set<String> existing = new LinkedHashSet<>();
        if (names.isEmpty()) {
            return existing;
        }
        String query = dialect.searchIndexExistsQuery(schema(entityType));
        if (query == null) {
            return existing;
        }
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            for (String name : names) {
                ps.setString(1, dialect.catalogIndexName(name));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getLong(1) > 0) {
                        existing.add(name);
                    }
                }
            }
        }
        return existing;
    }

    private static DataAccessException readFailure(Class<?> entityType, SQLException e) {
        return new DataAccessException("Cannot read the search indexes of " + entityType.getName() + ": " + e.getMessage(), e);
    }

    @Override
    public void sync(Class<?> entityType) {
        if (textSearchDialect == null || !configuration.isEnabled()) {
            return;
        }
        List<String> statements = textSearchDialect.buildSyncSearchIndex(searchIndexNames(entityType));
        if (statements.isEmpty()) {
            return;
        }
        try (Connection connection = dataSource().getConnection()) {
            execute(connection, entityType, statements);
        } catch (SQLException e) {
            throw readFailure(entityType, e);
        }
    }

    private List<String> searchIndexNames(Class<?> entityType) {
        return queryBuilder.searchIndexNames(entity(entityType));
    }

    @Nullable
    private String schema(Class<?> entityType) {
        return queryBuilder.searchIndexSchema(entity(entityType));
    }

    private PersistentEntity entity(Class<?> entityType) {
        return runtimeEntityRegistry.getEntity(entityType);
    }

    /**
     * Runs DDL and PL/SQL blocks as plain statements: they have no parameters, and a prepared statement would
     * have the driver look for bind markers in them, which the Oracle driver gets wrong for some statements.
     */
    private static void execute(Connection connection, Class<?> entityType, List<String> statements) {
        for (String statement : statements) {
            if (DataSettings.QUERY_LOG.isDebugEnabled()) {
                DataSettings.QUERY_LOG.debug("Executing search index statement: {}", statement);
            }
            try (Statement s = connection.createStatement()) {
                s.execute(statement);
            } catch (SQLException e) {
                throw new DataAccessException("Search index statement failed for " + entityType.getName() + ": " + e.getMessage(), e);
            }
        }
    }

    private DataSource dataSource() {
        return DelegatingDataSource.unwrapDataSource(beanLocator.getBean(DataSource.class, Qualifiers.byName(configuration.getName())));
    }
}
