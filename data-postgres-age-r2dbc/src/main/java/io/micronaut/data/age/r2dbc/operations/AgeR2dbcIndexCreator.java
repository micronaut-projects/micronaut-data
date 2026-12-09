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
package io.micronaut.data.age.r2dbc.operations;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.age.r2dbc.annotation.AgeR2dbcRepository;
import io.micronaut.data.graph.runtime.GraphRepositoryEntities;
import io.micronaut.data.graph.runtime.age.AgeConfiguration;
import io.micronaut.inject.qualifiers.Qualifiers;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.Set;

/**
 * Creates the indexes of the entities of Apache AGE R2DBC repositories at startup when
 * {@link AgeConfiguration#isCreateIndexes()} is enabled, in the graph of the connection factory of each repository,
 * and in the graph of each tenant on its first use. Startup waits for the indexes, as the JDBC repositories do.
 *
 * @author graemerocher
 * @since 5.3.0
 */
@Singleton
@Requires(property = AgeConfiguration.CREATE_INDEXES, value = StringUtils.TRUE)
@Internal
final class AgeR2dbcIndexCreator implements ApplicationEventListener<StartupEvent> {

    private final BeanContext beanContext;

    AgeR2dbcIndexCreator(BeanContext beanContext) {
        this.beanContext = beanContext;
    }

    @Override
    public void onApplicationEvent(StartupEvent event) {
        for (Map.Entry<String, Set<Class<?>>> entry : GraphRepositoryEntities.byDataSource(beanContext, AgeR2dbcRepository.class).entrySet()) {
            AgeR2dbcRepositoryOperations operations = beanContext.getBean(AgeR2dbcRepositoryOperations.class, Qualifiers.byName(entry.getKey()));
            if (operations instanceof DefaultAgeR2dbcRepositoryOperations defaultOperations) {
                defaultOperations.createIndexes(entry.getValue()).block();
            }
        }
    }
}
