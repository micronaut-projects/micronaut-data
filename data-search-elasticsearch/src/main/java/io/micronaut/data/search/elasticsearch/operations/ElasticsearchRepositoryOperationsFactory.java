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
package io.micronaut.data.search.elasticsearch.operations;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.EachBean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.annotation.Internal;
import io.micronaut.data.model.runtime.AttributeConverterRegistry;
import io.micronaut.data.model.runtime.RuntimeEntityRegistry;
import io.micronaut.data.runtime.convert.DataConversionService;
import io.micronaut.data.runtime.date.DateTimeProvider;
import io.micronaut.data.search.document.conf.DocumentSearchConfiguration;
import io.micronaut.data.search.elasticsearch.transport.ElasticsearchStoreTransport;
import io.micronaut.json.JsonMapper;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.ExecutorService;

/**
 * Creates the {@link ElasticsearchRepositoryOperations} of each {@link ElasticsearchStoreTransport} bean, named like
 * the transport; the operations of the {@link io.micronaut.data.search.elasticsearch.transport.ElasticsearchSearchTransport}
 * of each client are a bean of their own, see {@link DefaultElasticsearchRepositoryOperations}.
 *
 * @since 5.3.0
 */
@Internal
@Factory
final class ElasticsearchRepositoryOperationsFactory {

    // shuts down the thread pool the operations created when no IO executor is configured
    private static final String CLOSE = "close";

    private final JsonMapper jsonMapper;
    private final DocumentSearchConfiguration configuration;
    private final DateTimeProvider<Object> dateTimeProvider;
    private final RuntimeEntityRegistry runtimeEntityRegistry;
    private final DataConversionService conversionService;
    private final AttributeConverterRegistry attributeConverterRegistry;
    private final BeanContext beanContext;
    private final @Nullable ExecutorService executorService;

    ElasticsearchRepositoryOperationsFactory(JsonMapper jsonMapper,
                                             DocumentSearchConfiguration configuration,
                                             DateTimeProvider<Object> dateTimeProvider,
                                             RuntimeEntityRegistry runtimeEntityRegistry,
                                             DataConversionService conversionService,
                                             AttributeConverterRegistry attributeConverterRegistry,
                                             BeanContext beanContext,
                                             @Named("io") @Nullable ExecutorService executorService) {
        this.jsonMapper = jsonMapper;
        this.configuration = configuration;
        this.dateTimeProvider = dateTimeProvider;
        this.runtimeEntityRegistry = runtimeEntityRegistry;
        this.conversionService = conversionService;
        this.attributeConverterRegistry = attributeConverterRegistry;
        this.beanContext = beanContext;
        this.executorService = executorService;
    }

    /**
     * @param name The name of the transport bean
     * @param transport A transport of another implementation, such as a test double
     * @return The operations of the repositories of that name
     */
    @EachBean(ElasticsearchStoreTransport.class)
    @Bean(preDestroy = CLOSE)
    DefaultElasticsearchRepositoryOperations storeOperations(@Parameter @Nullable String name, @Parameter ElasticsearchStoreTransport transport) {
        return create(name, transport);
    }

    private DefaultElasticsearchRepositoryOperations create(@Nullable String name, io.micronaut.data.search.document.runtime.SearchTransport transport) {
        return new DefaultElasticsearchRepositoryOperations(name, transport, jsonMapper, configuration, dateTimeProvider,
            runtimeEntityRegistry, conversionService, attributeConverterRegistry, beanContext, executorService);
    }
}
