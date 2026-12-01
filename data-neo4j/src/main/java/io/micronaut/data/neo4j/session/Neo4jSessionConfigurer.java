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
package io.micronaut.data.neo4j.session;

import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.runtime.multitenancy.SchemaTenantResolver;
import org.jspecify.annotations.Nullable;
import org.neo4j.driver.AccessMode;
import org.neo4j.driver.BookmarkManager;
import org.neo4j.driver.BookmarkManagerConfig;
import org.neo4j.driver.BookmarkManagers;
import org.neo4j.driver.Driver;
import org.neo4j.driver.SessionConfig;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds the configuration of the sessions opened on one driver: the database, which is the tenant's database when
 * multi-tenancy uses a schema per tenant, the access mode, which is {@link AccessMode#READ} for a read-only connection
 * so that a cluster routes it to a reader, and the bookmark manager shared by the sessions of a database so that each
 * session sees the writes of the sessions before it.
 *
 * <p>The sessions of the configured database share the bookmark manager of the driver, also used by
 * {@link Driver#executableQuery(String)}. Each tenant database has a bookmark manager of its own, so that the sessions
 * of a tenant neither wait for nor carry the bookmarks of the other tenants.</p>
 *
 * <p>The database of the default driver is set with {@code micronaut.data.neo4j.database}, and that of a driver named
 * {@code name} with {@code micronaut.data.neo4j.databases.name}. Bookmarks are shared unless
 * {@code micronaut.data.neo4j.bookmarks} is {@code false}.</p>
 *
 * @author graemerocher
 * @since 5.3.0
 */
@EachBean(Neo4jDriverRegistration.class)
@Internal
public final class Neo4jSessionConfigurer {

    private final String name;
    private final @Nullable String database;
    private final @Nullable BookmarkManager bookmarkManager;
    private final @Nullable SchemaTenantResolver tenantResolver;
    private final Map<String, BookmarkManager> tenantBookmarkManagers = new ConcurrentHashMap<>();

    Neo4jSessionConfigurer(@Parameter Neo4jDriverRegistration registration,
                           Neo4jGraphConfiguration configuration,
                           @Nullable SchemaTenantResolver tenantResolver) {
        this.name = registration.name();
        Driver driver = registration.driver();
        this.database = configuration.databaseOf(this.name);
        this.bookmarkManager = configuration.isBookmarks() ? driver.executableQueryBookmarkManager() : null;
        this.tenantResolver = tenantResolver;
    }

    /**
     * @return The name of the driver
     */
    public String getName() {
        return name;
    }

    /**
     * @return The configuration of a new session that may write, on the database of the current tenant
     */
    public SessionConfig sessionConfig() {
        return sessionConfig(ConnectionDefinition.DEFAULT);
    }

    /**
     * @param definition The definition of the connection the session is opened for
     * @return The configuration of a new session on the database of the current tenant, in read access mode when
     * the connection is read-only
     */
    public SessionConfig sessionConfig(ConnectionDefinition definition) {
        String tenantDatabase = tenantResolver == null ? null : tenantResolver.resolveTenantSchemaName();
        boolean readOnly = definition.isReadOnly().orElse(false);
        return build(tenantDatabase != null ? tenantDatabase : database, readOnly);
    }

    /**
     * The configuration of a session on the configured database of the driver, which does not consult the tenant
     * resolver, for work outside the request of a tenant such as creating indexes at startup.
     *
     * @return The configuration of a new session that may write, on the configured database
     */
    public SessionConfig configuredDatabaseSessionConfig() {
        return build(database, false);
    }

    private SessionConfig build(@Nullable String sessionDatabase, boolean readOnly) {
        SessionConfig.Builder builder = SessionConfig.builder()
            .withDefaultAccessMode(readOnly ? AccessMode.READ : AccessMode.WRITE);
        if (sessionDatabase != null) {
            builder.withDatabase(sessionDatabase);
        }
        BookmarkManager manager = bookmarkManager(sessionDatabase);
        if (manager != null) {
            builder.withBookmarkManager(manager);
        }
        return builder.build();
    }

    private @Nullable BookmarkManager bookmarkManager(@Nullable String sessionDatabase) {
        if (bookmarkManager == null || sessionDatabase == null || Objects.equals(sessionDatabase, database)) {
            return bookmarkManager;
        }
        // Bookmarks hold the transactions of one database: sharing one manager would make each tenant wait for the
        // writes of every other tenant, and grow with the number of tenants
        return tenantBookmarkManagers.computeIfAbsent(sessionDatabase,
            ignored -> BookmarkManagers.defaultManager(BookmarkManagerConfig.builder().build()));
    }
}
