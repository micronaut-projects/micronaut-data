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
package io.micronaut.data.connection.jdbc.advice;

import org.jspecify.annotations.NonNull;
import io.micronaut.context.BeanLocator;
import io.micronaut.context.Qualifier;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.qualifiers.EachBeanQualifier;
import io.micronaut.inject.qualifiers.PrimaryQualifier;

import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import javax.sql.DataSource;
import java.sql.Connection;

/**
 * Contextual aware data source implementation.
 *
 * @author graemerocher
 * @since 1.0.1
 */
@Singleton
public final class ContextualAwareDataSource implements BeanCreatedEventListener<DataSource> {
    private final BeanLocator beanLocator;

    /**
     * Create a new DelegatingDataSource.
     *
     * @param beanLocator The bean locator
     */
    public ContextualAwareDataSource(BeanLocator beanLocator) {
        this.beanLocator = beanLocator;
    }

    @Override
    public DataSource onCreated(BeanCreatedEvent<DataSource> event) {
        return new DataSourceProxy(event.getBean(), event.getBeanDefinition());
    }

    /**
     * Finds the {@link ContextualConnection} of a data source. The name of the data source bean does not identify it: it
     * is the same for every data source without a name, and for a named one that is also primary.
     *
     * @param dataSourceDefinition The definition of the data source
     * @return The connection
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Connection findConnection(BeanDefinition<DataSource> dataSourceDefinition) {
        Qualifier<Connection> declaredQualifier = (Qualifier) dataSourceDefinition.getDeclaredQualifier();
        if (declaredQualifier != null) {
            return beanLocator.getBean(Connection.class, declaredQualifier);
        }
        Qualifier<Connection> originQualifier = new EachBeanQualifier<>(dataSourceDefinition);
        if (dataSourceDefinition.isPrimary()) {
            // the connection of the only primary data source is qualified as primary and not by its origin
            return beanLocator.findBean(Connection.class, originQualifier)
                .orElseGet(() -> beanLocator.getBean(Connection.class, PrimaryQualifier.instance()));
        }
        return beanLocator.getBean(Connection.class, originQualifier);
    }

    /**
     * The transaction aware proxy implementation.
     *
     * @author graemerocher
     * @since 1.0.1
     */
    private final class DataSourceProxy extends DelegatingDataSource {
        private final BeanDefinition<DataSource> definition;
        @Nullable
        private Connection transactionAwareConnection;

        /**
         * Create a new DelegatingDataSource.
         *
         * @param targetDataSource the target DataSource
         * @param definition       The definition of the data source
         */
        DataSourceProxy(@NonNull DataSource targetDataSource, BeanDefinition<DataSource> definition) {
            super(targetDataSource);
            this.definition = definition;
        }

        @Override
        public Connection getConnection() {
            return getTransactionAwareConnection();
        }

        private Connection getTransactionAwareConnection() {
            if (transactionAwareConnection == null) {
                transactionAwareConnection = findConnection(definition);
            }
            return transactionAwareConnection;
        }
    }
}
