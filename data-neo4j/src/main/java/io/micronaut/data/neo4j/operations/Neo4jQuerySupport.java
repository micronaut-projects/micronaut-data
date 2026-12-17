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
package io.micronaut.data.neo4j.operations;

import io.micronaut.core.annotation.Internal;
import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.exceptions.DataIntegrityViolationException;
import org.neo4j.driver.exceptions.ClientException;
import org.neo4j.driver.exceptions.Neo4jException;
import org.slf4j.Logger;

import java.util.Map;

/**
 * Shared logging and exception translation for blocking and reactive Neo4j repository operations.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Internal
final class Neo4jQuerySupport {

    private Neo4jQuerySupport() {
    }

    static void log(Logger log, boolean reactive, String query, Map<String, Object> parameters) {
        if (log.isTraceEnabled()) {
            // Parameter values may hold personal data, so they are logged at TRACE only
            log.trace(reactive ? "Executing reactive Cypher: {} with parameters {}" : "Executing Cypher: {} with parameters {}", query, parameters);
        } else if (log.isDebugEnabled()) {
            log.debug(reactive ? "Executing reactive Cypher: {}" : "Executing Cypher: {}", query);
        }
    }

    static DataAccessException error(String query, Neo4jException e) {
        String message = "Error executing Cypher query [" + query + "]: " + e.getMessage();
        if (e instanceof ClientException client && client.code() != null && client.code().contains("ConstraintValidationFailed")) {
            return new DataIntegrityViolationException(message, e);
        }
        return new DataAccessException(message, e);
    }
}
