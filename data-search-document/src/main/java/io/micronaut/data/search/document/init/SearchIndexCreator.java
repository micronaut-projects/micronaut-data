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
package io.micronaut.data.search.document.init;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.model.runtime.RuntimePersistentEntity;
import io.micronaut.data.runtime.config.SchemaGenerate;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.DocumentSearchRepositoryOperations;
import io.micronaut.data.search.document.runtime.SearchTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Creates on startup the index of every entity a document search repository stores, so each index
 * has explicit keyword mappings rather than dynamic ones. An index is created on the store of the
 * repositories of its entity, see {@link SearchIndexTargets}.
 *
 * @since 5.3.0
 */
@Context
@Internal
@Requires(property = DocumentSearchConfiguration.CREATE_INDEXES_PROPERTY, notEquals = StringUtils.FALSE)
@Requires(beans = DocumentSearchRepositoryOperations.class)
public final class SearchIndexCreator {

    private static final Logger LOG = LoggerFactory.getLogger(SearchIndexCreator.class);

    /**
     * @param operations Every document search operations bean
     * @param runtimeEntityRegistry The entity registry
     * @param configuration The configuration
     * @param beanContext The bean context, to find the document search repositories
     */
    SearchIndexCreator(List<DocumentSearchRepositoryOperations> operations,
                       RuntimeEntityRegistry runtimeEntityRegistry,
                       DocumentSearchConfiguration configuration,
                       BeanContext beanContext) {
        SchemaGenerate schemaGenerate = configuration.getSchemaGenerate();
        if (schemaGenerate == SchemaGenerate.NONE) {
            return;
        }
        for (Map.Entry<Class<?>, List<DocumentSearchRepositoryOperations>> target : SearchIndexTargets.resolve(beanContext, operations).entrySet()) {
            RuntimePersistentEntity<?> entity = runtimeEntityRegistry.getEntity(target.getKey());
            for (DocumentSearchRepositoryOperations ops : target.getValue()) {
                createIndex(ops, entity, schemaGenerate);
            }
        }
    }

    private static void createIndex(DocumentSearchRepositoryOperations ops, RuntimePersistentEntity<?> entity, SchemaGenerate schemaGenerate) {
        Class<?> type = entity.getIntrospection().getBeanType();
        String index = ops.getIndexName(type);
        SearchTransport transport = ops.getTransport();
        boolean exists = transport.indexExists(index);
        if (exists && schemaGenerate == SchemaGenerate.CREATE_DROP) {
            if (LOG.isInfoEnabled()) {
                LOG.info("Dropping search index: {} for entity: {}", index, type.getName());
            }
            transport.deleteIndex(index);
            exists = false;
        }
        if (!exists) {
            if (LOG.isInfoEnabled()) {
                LOG.info("Creating search index: {} for entity: {}", index, type.getName());
            }
            // another instance of the application starting at the same time may create it first
            SearchIndexTargets.createIndex(transport, index, SearchIndexDefinitions.mappingFor(entity, transport));
        }
    }
}
