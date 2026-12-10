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

import io.micronaut.context.BeanContext;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.graph.runtime.GraphRepositoryEntities;
import io.micronaut.data.neo4j.annotation.Neo4jRepository;
import io.micronaut.data.neo4j.session.Neo4jGraphConfiguration;
import io.micronaut.inject.qualifiers.Qualifiers;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.Set;

/**
 * Creates the indexes and unique constraints of the entities of Neo4j repositories at startup when
 * {@code micronaut.data.neo4j.create-indexes} is {@code true}.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Singleton
@Internal
final class Neo4jIndexCreator implements ApplicationEventListener<StartupEvent> {

    private final BeanContext beanContext;
    private final Neo4jGraphConfiguration configuration;

    Neo4jIndexCreator(BeanContext beanContext, Neo4jGraphConfiguration configuration) {
        this.beanContext = beanContext;
        this.configuration = configuration;
    }

    @Override
    public void onApplicationEvent(StartupEvent event) {
        if (!configuration.isCreateIndexes()) {
            return;
        }
        for (Map.Entry<String, Set<Class<?>>> entry : GraphRepositoryEntities.byDataSource(beanContext, Neo4jRepository.class).entrySet()) {
            // Repositories of a driver that is not configured are skipped, as they cannot run either
            beanContext.findBean(Neo4jRepositoryOperations.class, Qualifiers.byName(entry.getKey()))
                .filter(DefaultNeo4jRepositoryOperations.class::isInstance)
                .map(DefaultNeo4jRepositoryOperations.class::cast)
                .ifPresent(operations -> operations.createIndexes(entry.getValue()));
        }
    }
}
