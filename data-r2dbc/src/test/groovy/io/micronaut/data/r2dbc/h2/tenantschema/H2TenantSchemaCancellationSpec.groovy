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
package io.micronaut.data.r2dbc.h2.tenantschema

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.r2dbc.connection.DefaultR2dbcReactorConnectionOperations
import io.micronaut.data.r2dbc.operations.R2dbcOperations
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.Statement
import jakarta.inject.Singleton
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.time.Duration

/**
 * The pool has a single connection: an operation that is cancelled must switch the connection back to its schema before
 * the next operation gets it. The statements that switch the connection are slowed down, so that the switch back is
 * still running when a cleanup that doesn't wait for it would return the connection to the pool.
 */
class H2TenantSchemaCancellationSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run([
            'tenant-schema-spec'                              : true,
            'tenant-schema-cancellation-spec'                 : true,
            'r2dbc.datasources.default.url'                   : "r2dbc:pool:h2:mem:///tenantschemacancellation",
            'r2dbc.datasources.default.username'              : '',
            'r2dbc.datasources.default.password'              : '',
            'r2dbc.datasources.default.options.maxSize'       : '1',
            'r2dbc.datasources.default.options.initialSize'   : '1',
            'r2dbc.datasources.default.options.DB_CLOSE_DELAY': '-1',
            'r2dbc.datasources.default.dialect'               : 'h2',
            'micronaut.data.multi-tenancy.mode'               : 'SCHEMA'
    ])

    @Shared
    DefaultR2dbcReactorConnectionOperations connectionOperations = context.getBean(DefaultR2dbcReactorConnectionOperations)

    @Shared
    R2dbcOperations r2dbcOperations = context.getBean(R2dbcOperations)

    @Shared
    TestTenantResolver tenantResolver = context.getBean(TestTenantResolver)

    @Shared
    SlowSchemaStatements slowStatements = context.getBean(SlowSchemaStatements)

    void setupSpec() {
        tenantResolver.tenant = null
        query("CREATE SCHEMA IF NOT EXISTS FOO")
    }

    void setup() {
        // Independent of the previous feature
        tenantResolver.tenant = null
        query("SET SCHEMA PUBLIC")
    }

    void cleanup() {
        tenantResolver.tenant = null
        slowStatements.switchBackDelay = Duration.ZERO
        slowStatements.switchDelay = Duration.ZERO
    }

    void "a cancelled connection of the R2DBC operations is switched back to its schema before it returns to the pool"() {
        given:
            slowStatements.switchBackDelay = Duration.ofMillis(500)
            tenantResolver.tenant = "foo"

        when: "the operation is cancelled after the connection was switched to the schema of the tenant"
            def schemaInScope = Flux.from(r2dbcOperations.withConnection { connection ->
                currentSchema(connection).concatWith(Flux.never())
            }).take(1).blockLast()
            tenantResolver.tenant = null

        then: "the next operation gets the connection once it is switched back"
            schemaInScope == "FOO"
            query("SELECT SCHEMA()") == "PUBLIC"
    }

    void "a connection of the R2DBC operations that is cancelled during the switch is switched back to its schema"() {
        given: "the switch runs, and signals its completion late"
            slowStatements.switchDelay = Duration.ofMillis(500)
            tenantResolver.tenant = "foo"

        when:
            def values = Flux.from(r2dbcOperations.withConnection { connection -> currentSchema(connection) })
                    .take(Duration.ofMillis(100))
                    .collectList()
                    .block()
            tenantResolver.tenant = null

        then:
            values.isEmpty()
            query("SELECT SCHEMA()") == "PUBLIC"
    }

    void "a cancelled connection scope of a tenant is switched back to its schema before it returns to the pool"() {
        given:
            slowStatements.switchBackDelay = Duration.ofMillis(500)
            tenantResolver.tenant = "foo"

        when:
            def schemaInScope = connectionOperations.withConnectionFlux(ConnectionDefinition.DEFAULT, status ->
                    currentSchema(status.connection).concatWith(Flux.never())
            ).take(1).blockLast()
            tenantResolver.tenant = null

        then:
            schemaInScope == "FOO"
            query("SELECT SCHEMA()") == "PUBLIC"
    }

    private static Flux<String> currentSchema(Connection connection) {
        return Flux.from(connection.createStatement("SELECT SCHEMA()").execute())
                .flatMap(result -> result.map((row, metadata) -> String.valueOf(row.get(0))))
    }

    private String query(String sql) {
        return Flux.from(connectionOperations.withConnection(ConnectionDefinition.DEFAULT, status ->
                Flux.from(status.connection.createStatement(sql).execute())
                        .flatMap(result -> result.map((row, metadata) -> String.valueOf(row.get(0))))
        )).blockLast()
    }
}

/**
 * Slows down the statements that switch a connection to the schema of a tenant and back.
 */
@Requires(property = "tenant-schema-cancellation-spec")
@Singleton
class SlowSchemaStatements implements BeanCreatedEventListener<ConnectionFactory> {

    volatile Duration switchDelay = Duration.ZERO
    volatile Duration switchBackDelay = Duration.ZERO

    @Override
    ConnectionFactory onCreated(BeanCreatedEvent<ConnectionFactory> event) {
        return proxy(ConnectionFactory, event.bean) { Method method, Object[] args, Object result ->
            if (method.name == "create") {
                return Mono.from(result).map { Connection connection -> slowSchemaStatements(connection) }
            }
            return result
        }
    }

    private Connection slowSchemaStatements(Connection connection) {
        return proxy(Connection, connection) { Method method, Object[] args, Object result ->
            if (method.name == "createStatement") {
                String sql = args[0] as String
                if (sql.startsWith('SET SCHEMA "PUBLIC"')) {
                    // The switch back runs late
                    return delayed(result as Statement) { Flux<?> execute -> execute.delaySubscription(switchBackDelay) }
                }
                if (sql.startsWith("SET SCHEMA")) {
                    // The switch runs, and signals its completion late
                    return delayed(result as Statement) { Flux<?> execute -> execute.delaySequence(switchDelay) }
                }
            }
            return result
        }
    }

    private static Statement delayed(Statement statement, Closure<Flux<?>> delay) {
        return proxy(Statement, statement) { Method method, Object[] args, Object result ->
            if (method.name == "execute") {
                return delay.call(Flux.from(result as org.reactivestreams.Publisher))
            }
            return result
        }
    }

    private static <T> T proxy(Class<T> type, T delegate, Closure<Object> handler) {
        return (T) Proxy.newProxyInstance(SlowSchemaStatements.classLoader, [type] as Class[], { Object proxy, Method method, Object[] args ->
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
