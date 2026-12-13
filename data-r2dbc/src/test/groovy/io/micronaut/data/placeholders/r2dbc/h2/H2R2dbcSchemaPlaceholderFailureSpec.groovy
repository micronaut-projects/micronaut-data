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
package io.micronaut.data.placeholders.r2dbc.h2

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.placeholders.r2dbc.h2.generated.GeneratedPlaceholderItem
import io.micronaut.data.runtime.config.SchemaGenerate
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Singleton
import reactor.core.publisher.Mono
import spock.lang.Specification
import spock.lang.Unroll

import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

/**
 * A placeholder without a value in the generated schema statements fails the schema generation, and the connection
 * the generation acquired is closed.
 */
class H2R2dbcSchemaPlaceholderFailureSpec extends Specification {

    @Unroll
    void 'a missing sequence property fails the schema generation and closes its connection (batch #batch)'() {
        given:
        ConnectionCounter.reset()

        when:
        ApplicationContext.run([
                'spec.name'                                : 'H2R2dbcSchemaPlaceholderFailureSpec',
                'r2dbc.datasources.default.url'            : "r2dbc:h2:mem:///placeholderfailure${batch};DB_CLOSE_DELAY=10",
                'r2dbc.datasources.default.username'       : '',
                'r2dbc.datasources.default.password'       : '',
                'r2dbc.datasources.default.dialect'        : 'h2',
                'r2dbc.datasources.default.schema-generate': SchemaGenerate.CREATE.name(),
                'r2dbc.datasources.default.batch-generate' : batch,
                'r2dbc.datasources.default.packages'       : getClass().package.name
        ]).close()

        then:"The missing property is reported"
        def e = thrown(Exception)
        rootMessage(e).contains('missing.sequence')

        and:"The connection of the schema generation was closed"
        ConnectionCounter.created.get() > 0
        ConnectionCounter.closed.get() == ConnectionCounter.created.get()

        where:
        batch << [true, false]
    }

    void 'an entity outside the configured packages is not generated, its placeholders without a value do not fail the generation'() {
        given:
        ApplicationContext context = ApplicationContext.run([
                'spec.name'                                : 'H2R2dbcSchemaPlaceholderFailureSpec',
                'r2dbc.datasources.default.url'            : 'r2dbc:h2:mem:///placeholderotherpackage;DB_CLOSE_DELAY=10',
                'r2dbc.datasources.default.username'       : '',
                'r2dbc.datasources.default.password'       : '',
                'r2dbc.datasources.default.dialect'        : 'h2',
                'r2dbc.datasources.default.schema-generate': SchemaGenerate.CREATE.name(),
                'r2dbc.datasources.default.packages'       : GeneratedPlaceholderItem.package.name
        ])

        when:"The table of the configured package was created"
        Long count = Mono.usingWhen(context.getBean(ConnectionFactory).create(),
                connection -> Mono.from(connection.createStatement('SELECT COUNT(*) FROM generated_placeholder_item').execute())
                        .flatMap(result -> Mono.from(result.map((row, metadata) -> row.get(0, Long)))),
                Connection::close).block()

        then:
        count == 0L

        cleanup:
        context?.close()
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e
        while (current.cause != null) {
            current = current.cause
        }
        return current.message
    }
}

@MappedEntity("missing_placeholder_item")
class MissingPlaceholderItem {
    @Id
    @GeneratedValue(value = GeneratedValue.Type.SEQUENCE, ref = '${missing.sequence}')
    Long id
    String name
}

/**
 * Counts the connections created and closed by the R2DBC connection factory.
 */
@Requires(property = "spec.name", value = "H2R2dbcSchemaPlaceholderFailureSpec")
@Singleton
class ConnectionCounter implements BeanCreatedEventListener<ConnectionFactory> {

    static final AtomicInteger created = new AtomicInteger()
    static final AtomicInteger closed = new AtomicInteger()

    static void reset() {
        created.set(0)
        closed.set(0)
    }

    @Override
    ConnectionFactory onCreated(BeanCreatedEvent<ConnectionFactory> event) {
        return proxy(ConnectionFactory, event.bean) { Method method, Object[] args, Object result ->
            if (method.name == "create") {
                return Mono.from(result).map { Connection connection ->
                    created.incrementAndGet()
                    countClose(connection)
                }
            }
            return result
        }
    }

    private static Connection countClose(Connection connection) {
        return proxy(Connection, connection) { Method method, Object[] args, Object result ->
            if (method.name == "close") {
                return Mono.from(result).doOnSuccess { closed.incrementAndGet() }
            }
            return result
        }
    }

    private static <T> T proxy(Class<T> type, T delegate, Closure<Object> handler) {
        return (T) Proxy.newProxyInstance(ConnectionCounter.classLoader, [type] as Class[], { Object proxy, Method method, Object[] args ->
            Object result
            try {
                result = method.invoke(delegate, args)
            } catch (InvocationTargetException e) {
                throw e.cause
            }
            return handler.call(method, args, result)
        } as InvocationHandler)
    }
}
