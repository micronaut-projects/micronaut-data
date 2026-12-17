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
package io.micronaut.data.search.opensearch.operations;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.document.runtime.DefaultDocumentSearchRepositoryOperations;
import io.micronaut.data.search.document.runtime.SearchTransport;
import io.micronaut.data.search.opensearch.transport.OpenSearchSearchTransport;
import io.micronaut.json.JsonMapper;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;
import org.opensearch.client.opensearch.OpenSearchClient;

import java.util.concurrent.ExecutorService;

/**
 * The {@link OpenSearchRepositoryOperations} of each {@code OpenSearchClient} bean, over an
 * {@link OpenSearchSearchTransport} of that client and named like it, so a repository annotated
 * {@code @OpenSearchRepository("other")} uses the client named {@code other}; the operations of another
 * {@link io.micronaut.data.search.opensearch.transport.OpenSearchStoreTransport} are created by
 * {@link OpenSearchRepositoryOperationsFactory}.
 *
 * @since 5.3.0
 */
@Internal
@EachBean(OpenSearchClient.class)
public final class DefaultOpenSearchRepositoryOperations extends DefaultDocumentSearchRepositoryOperations implements OpenSearchRepositoryOperations {

    /**
     * @param name The client name, {@code null} for the unqualified client
     * @param client The client
     * @param jsonMapper The JSON mapper
     * @param configuration The configuration
     * @param dateTimeProvider The date time provider
     * @param runtimeEntityRegistry The entity registry
     * @param conversionService The conversion service
     * @param attributeConverterRegistry The attribute converter registry
     * @param beanContext The bean context
     * @param executorService The IO executor for the blocking fallback of reactive repositories
     */
    @Inject
    public DefaultOpenSearchRepositoryOperations(@Parameter @Nullable String name,
                                                    @Parameter OpenSearchClient client,
                                                    JsonMapper jsonMapper,
                                                    DocumentSearchConfiguration configuration,
                                                    DateTimeProvider<Object> dateTimeProvider,
                                                    RuntimeEntityRegistry runtimeEntityRegistry,
                                                    DataConversionService conversionService,
                                                    AttributeConverterRegistry attributeConverterRegistry,
                                                    BeanContext beanContext,
                                                    @Named("io") @Nullable ExecutorService executorService) {
        this(name, new OpenSearchSearchTransport(client), jsonMapper, configuration, dateTimeProvider, runtimeEntityRegistry, conversionService,
            attributeConverterRegistry, beanContext, executorService);
    }

    /**
     * @param name The transport bean name, {@code null} for an unqualified one
     * @param transport The transport
     * @param jsonMapper The JSON mapper
     * @param configuration The configuration
     * @param dateTimeProvider The date time provider
     * @param runtimeEntityRegistry The entity registry
     * @param conversionService The conversion service
     * @param attributeConverterRegistry The attribute converter registry
     * @param beanContext The bean context
     * @param executorService The IO executor for the blocking fallback of reactive repositories
     */
    public DefaultOpenSearchRepositoryOperations(@Nullable String name,
                                                    SearchTransport transport,
                                                    JsonMapper jsonMapper,
                                                    DocumentSearchConfiguration configuration,
                                                    DateTimeProvider<Object> dateTimeProvider,
                                                    RuntimeEntityRegistry runtimeEntityRegistry,
                                                    DataConversionService conversionService,
                                                    AttributeConverterRegistry attributeConverterRegistry,
                                                    BeanContext beanContext,
                                                    @Nullable ExecutorService executorService) {
        super(name, transport, jsonMapper, configuration, dateTimeProvider, runtimeEntityRegistry, conversionService,
            attributeConverterRegistry, beanContext, executorService);
    }
}
