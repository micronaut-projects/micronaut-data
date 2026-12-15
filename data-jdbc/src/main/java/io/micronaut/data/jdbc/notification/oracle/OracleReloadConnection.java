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
package io.micronaut.data.jdbc.notification.oracle;

import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionOperations;
import io.micronaut.data.jdbc.config.DataJdbcConfiguration;

import java.sql.Connection;

/**
 * The connection handling that batched entity reloads share with single-row repository reads.
 *
 * <p>A batch opens a connection scope with the same definition as a repository read operation,
 * including the configured read-only flag, and is rejected like a repository read when no
 * connection is open and a connection per operation is not allowed.</p>
 *
 * @param connectionOperations        the datasource's connection operations
 * @param definition                  the connection definition of a single read operation
 * @param allowConnectionPerOperation whether a read may open its own connection
 */
record OracleReloadConnection(ConnectionOperations<Connection> connectionOperations,
                              ConnectionDefinition definition,
                              boolean allowConnectionPerOperation) {

    /**
     * Creates the reload connection handling from the datasource's JDBC configuration.
     *
     * @param connectionOperations the datasource's connection operations
     * @param configuration        the datasource's JDBC configuration
     * @return the reload connection handling
     */
    static OracleReloadConnection of(ConnectionOperations<Connection> connectionOperations,
                                     DataJdbcConfiguration configuration) {
        return new OracleReloadConnection(connectionOperations,
            configuration.isReadOnlyConnectionPerOperation() ? ConnectionDefinition.READ_ONLY : ConnectionDefinition.DEFAULT,
            configuration.isAllowConnectionPerOperation());
    }
}
