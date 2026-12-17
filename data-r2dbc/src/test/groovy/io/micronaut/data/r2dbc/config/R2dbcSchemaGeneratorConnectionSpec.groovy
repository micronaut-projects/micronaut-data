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
package io.micronaut.data.r2dbc.config

import io.micronaut.context.ApplicationContext
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.config.restore.R2dbcSchemaRestoreNote
import io.micronaut.data.r2dbc.operations.R2dbcSchemaHandler
import io.micronaut.data.runtime.config.SchemaGenerate
import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionMetadata
import io.r2dbc.spi.Result
import io.r2dbc.spi.Statement
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.BiFunction

/**
 * The schema generator closes its connection however the generation ends, after it switched the connection back to its schema.
 */
class R2dbcSchemaGeneratorConnectionSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run()

    List<String> statements = new CopyOnWriteArrayList<>()
    AtomicInteger closes = new AtomicInteger()
    List<String> restored = new CopyOnWriteArrayList<>()
    List<String> events = new CopyOnWriteArrayList<>()
    CountDownLatch closed = new CountDownLatch(1)

    void "a cancelled generation switches the connection back before it closes it"() {
        given: "a generation that doesn't end, and a restore that takes a while"
            def generating = new CountDownLatch(1)
            def handler = handler(Mono.just("PUBLIC"),
                    Mono.delay(Duration.ofMillis(300)).then(Mono.fromRunnable { events << "restored" }),
                    Mono.<Void>never().doOnSubscribe { generating.countDown() })
            def generator = generator(handler, Dialect.H2, "gen")
            def thread = new Thread({
                try {
                    generator.createSchema(context)
                } catch (Exception ignored) {
                    // the interrupt of the blocking generation
                }
            })

        when: "the blocking generation is interrupted, which cancels it"
            thread.start()
            assert generating.await(10, TimeUnit.SECONDS)
            thread.interrupt()
            thread.join(10_000)

        then: "the connection is closed once, after the restore completed"
            closed.await(10, TimeUnit.SECONDS)
            restored == ["PUBLIC"]
            events == ["restored", "closed"]
            closes.get() == 1
    }

    void "the connection is closed when the schema setting can't be read"() {
        given:
            def handler = handler(Mono.error(new IllegalStateException("read failed")), Mono.empty())

        when:
            generator(handler, Dialect.H2, "gen").createSchema(context)

        then:
            def e = thrown(IllegalStateException)
            e.message == "read failed"
            closes.get() == 1
            statements.isEmpty()
    }

    void "the connection is closed when the schema setting can't be restored"() {
        given:
            def handler = handler(Mono.just("PUBLIC"), Mono.error(new IllegalStateException("restore failed")))

        when:
            generator(handler, Dialect.H2, "gen").createSchema(context)

        then: "Reactor reports the failure of a cleanup in an exception of its own"
            def e = thrown(RuntimeException)
            e.cause.message == "restore failed"
            restored == ["PUBLIC"]
            closes.get() == 1
    }

    void "the connection is switched back and closed when the generation fails"() {
        given:
            def handler = handler(Mono.just("PUBLIC"), Mono.empty(), Mono.error(new IllegalStateException("create failed")))

        when:
            generator(handler, Dialect.H2, "gen").createSchema(context)

        then:
            def e = thrown(IllegalStateException)
            e.message == "create failed"
            restored == ["PUBLIC"]
            closes.get() == 1
    }

    void "an Oracle session is switched back to its schema with a schema handler that doesn't read the schema setting"() {
        given: "a handler that implements only the methods it had before"
            List<String> used = []
            def handler = new R2dbcSchemaHandler() {
                @Override
                Publisher<Void> createSchema(Connection connection, Dialect dialect, String name) {
                    return Mono.empty()
                }

                @Override
                Publisher<Void> useSchema(Connection connection, Dialect dialect, String name) {
                    return Mono.fromRunnable { used << name }
                }
            }

        when:
            generator(handler, Dialect.ORACLE, "GEN").createSchema(context)

        then: "the generator reads the current schema, and restores it after the generation"
            statements.first() == "SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL"
            statements.last() == SchemaNameUtils.ORACLE_RESTORE_CURRENT_SCHEMA + " <- APP"
            statements.size() > 2
            used == ["GEN"]
            closes.get() == 1
    }

    void "an Oracle session that isn't switched to a generated schema doesn't read or restore its schema"() {
        given:
            def handler = handler(Mono.just("APP"), Mono.empty())

        when:
            generator(handler, Dialect.ORACLE, null).createSchema(context)

        then: "the table is still created"
            statements.any { it.toUpperCase().contains("CREATE TABLE") && it.toLowerCase().contains("schema_restore_note") }
            statements.every { !it.contains("CURRENT_SCHEMA") }
            restored.isEmpty()
            closes.get() == 1
    }

    void "the schema setting read by the schema handler is restored instead on Oracle"() {
        given:
            def handler = handler(Mono.just("APP"), Mono.empty())

        when:
            generator(handler, Dialect.ORACLE, "GEN").createSchema(context)

        then:
            restored == ["APP"]
            statements.every { !it.contains("CURRENT_SCHEMA") }
            closes.get() == 1
    }

    private R2dbcSchemaHandler handler(Mono<String> read, Mono<Void> restore, Mono<Void> create = Mono.empty()) {
        return new R2dbcSchemaHandler() {
            @Override
            Publisher<Void> createSchema(Connection connection, Dialect dialect, String name) {
                return create
            }

            @Override
            Publisher<Void> useSchema(Connection connection, Dialect dialect, String name) {
                return Mono.empty()
            }

            @Override
            Publisher<String> readSchemaSetting(Connection connection, Dialect dialect) {
                return read
            }

            @Override
            Publisher<Void> restoreSchemaSetting(Connection connection, Dialect dialect, String setting) {
                return Mono.defer {
                    restored << setting
                    return restore
                }
            }
        }
    }

    private R2dbcSchemaGenerator generator(R2dbcSchemaHandler handler, Dialect dialect, String generatedSchema) {
        def factory = Stub(ConnectionFactory) {
            create() >> { Mono.just(connection()) }
        }
        def configuration = new DataR2dbcConfiguration("default", factory, null)
        configuration.setDialect(dialect)
        configuration.setSchemaGenerate(SchemaGenerate.CREATE)
        configuration.setSchemaGenerateName(generatedSchema)
        configuration.setPackages([R2dbcSchemaRestoreNote.package.name])
        return new R2dbcSchemaGenerator([configuration], handler, [], [])
    }

    private Connection connection() {
        def metadata = Stub(ConnectionMetadata) {
            getDatabaseVersion() >> "23.4.0"
        }
        return Stub(Connection) {
            getMetadata() >> metadata
            createStatement(_ as String) >> { String sql -> statement(sql) }
            close() >> {
                Mono.fromRunnable {
                    events << "closed"
                    closes.incrementAndGet()
                    closed.countDown()
                }
            }
        }
    }

    private Statement statement(String sql) {
        List<Object> bound = []
        def result = Stub(Result) {
            getRowsUpdated() >> { Mono.just(0L) }
            map(_ as BiFunction) >> { Flux.just(Optional.of("APP")) }
        }
        Statement statement = Stub(Statement)
        statement.bind(_ as int, _) >> { int index, Object value ->
            bound << value
            return statement
        }
        statement.execute() >> {
            Flux.defer {
                statements << (bound ? sql + " <- " + bound.join(", ") : sql)
                Flux.just(result)
            }
        }
        return statement
    }
}
