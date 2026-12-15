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
package io.micronaut.data.jdbc.config

import io.micronaut.context.ApplicationContext
import io.micronaut.context.BeanLocator
import io.micronaut.data.jdbc.config.restore.SchemaRestoreNote
import io.micronaut.data.jdbc.operations.JdbcSchemaHandler
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.runtime.config.SchemaGenerate
import io.micronaut.data.runtime.multitenancy.internal.SchemaNameUtils
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import javax.sql.DataSource
import java.sql.CallableStatement
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement

/**
 * The schema generator switches an Oracle session back to its schema itself when the schema handler doesn't read the
 * schema setting, such as a custom handler that implements only the methods it had before.
 */
class SchemaGeneratorSchemaRestoreSpec extends Specification {

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run()

    void "an Oracle session is switched back to its schema with a schema handler that doesn't read the schema setting"() {
        given:
            List<String> used = []
            def handler = new JdbcSchemaHandler() {
                @Override
                void createSchema(Connection connection, Dialect dialect, String name) {
                }

                @Override
                void useSchema(Connection connection, Dialect dialect, String name) {
                    used << name
                }
            }
            def restore = Mock(CallableStatement)
            def connection = oracleConnection("APP")

        when:
            generator(handler, Dialect.ORACLE, "GEN").createOrValidateSchema(beanLocator(connection))

        then:
            1 * connection.prepareCall(SchemaNameUtils.ORACLE_RESTORE_CURRENT_SCHEMA) >> restore
            1 * restore.setString(1, "APP")
            1 * restore.execute()
            1 * connection.close()
            used == ["GEN"]
    }

    void "an Oracle session that isn't switched to a generated schema doesn't read or restore its schema"() {
        given:
            def handler = Mock(JdbcSchemaHandler)
            def connection = oracleConnection("APP")

        when:
            generator(handler, Dialect.ORACLE, null).createOrValidateSchema(beanLocator(connection))

        then:
            0 * handler.readSchemaSetting(*_)
            0 * handler.useSchema(*_)
            0 * handler.restoreSchemaSetting(*_)
            0 * connection.getSchema()
            0 * connection.prepareCall(_)
            1 * connection.close()
    }

    void "the schema setting read by the schema handler is restored instead"() {
        given:
            List<String> restored = []
            def handler = new JdbcSchemaHandler() {
                @Override
                void createSchema(Connection connection, Dialect dialect, String name) {
                }

                @Override
                void useSchema(Connection connection, Dialect dialect, String name) {
                }

                @Override
                String readSchemaSetting(Connection connection, Dialect dialect) {
                    return "APP"
                }

                @Override
                void restoreSchemaSetting(Connection connection, Dialect dialect, String setting) {
                    restored << setting
                }
            }
            def connection = oracleConnection("APP")

        when:
            generator(handler, Dialect.ORACLE, "GEN").createOrValidateSchema(beanLocator(connection))

        then:
            0 * connection.prepareCall(_)
            0 * connection.getSchema()
            restored == ["APP"]
    }

    void "the generator switches a connection that has no schema setting, without switching it back, as before"() {
        given: "no database selected on MySQL"
            def handler = Mock(JdbcSchemaHandler)
            def connection = oracleConnection("APP")

        when:
            generator(handler, Dialect.MYSQL, "GEN").createOrValidateSchema(beanLocator(connection))

        then:
            1 * handler.readSchemaSetting(_, Dialect.MYSQL) >> null
            1 * handler.createSchema(_, Dialect.MYSQL, "GEN")
            1 * handler.useSchema(_, Dialect.MYSQL, "GEN")
            0 * handler.restoreSchemaSetting(*_)
            0 * connection.prepareCall(_)
            1 * connection.close()
    }

    private SchemaGenerator generator(JdbcSchemaHandler handler, Dialect dialect, String generatedSchema) {
        def configuration = new DataJdbcConfiguration("default")
        configuration.setDialect(dialect)
        configuration.setSchemaGenerate(SchemaGenerate.CREATE)
        configuration.setSchemaGenerateName(generatedSchema)
        configuration.setPackages([SchemaRestoreNote.package.name])
        return new SchemaGenerator([configuration], handler, [], context.environment, [], [])
    }

    private BeanLocator beanLocator(Connection connection) {
        def dataSource = Stub(DataSource) {
            getConnection() >> connection
        }
        return Stub(BeanLocator) {
            getBean(RuntimeEntityRegistry) >> context.getBean(RuntimeEntityRegistry)
            getBean(DataSource, _) >> dataSource
            findBean(_) >> Optional.empty()
        }
    }

    private Connection oracleConnection(String schema) {
        def metadata = Stub(DatabaseMetaData) {
            getDatabaseMajorVersion() >> 23
            getDatabaseMinorVersion() >> 0
        }
        def statement = Stub(Statement)
        def preparedStatement = Stub(PreparedStatement) {
            executeQuery() >> Stub(ResultSet)
        }
        Connection connection = Mock(Connection)
        connection.getMetaData() >> metadata
        connection.getSchema() >> schema
        connection.createStatement() >> statement
        connection.prepareStatement(_) >> preparedStatement
        return connection
    }
}
