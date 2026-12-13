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
package io.micronaut.data.connection.jdbc.oracle

import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.connection.support.AbstractConnectionOperations
import io.micronaut.data.connection.support.DefaultConnectionStatus
import spock.lang.Specification

import javax.sql.DataSource
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.SQLClientInfoException
import java.sql.SQLException
import java.util.function.Function

class OracleClientInfoConnectionCustomizerSpec extends Specification {

    void "the connection borrowed to detect the database is closed (#productName)"() {
        given:
            def metaData = Mock(DatabaseMetaData) {
                getDatabaseProductName() >> productName
            }
            def connection = Mock(Connection) {
                getMetaData() >> metaData
            }
            def dataSource = Mock(DataSource) {
                getConnection() >> connection
            }
            def connectionOperations = Mock(AbstractConnectionOperations)

        when:
            new OracleClientInfoConnectionCustomizer(dataSource, connectionOperations, null)

        then:
            1 * connection.close()
            registrations * connectionOperations.addConnectionCustomizer(_)

        where:
            productName | registrations
            "Oracle"    | 1
            "H2"        | 0
    }

    void "the connection borrowed to detect the database is closed when reading the metadata fails"() {
        given:
            def connection = Mock(Connection) {
                getMetaData() >> { throw new SQLException("no metadata") }
            }
            def dataSource = Mock(DataSource) {
                getConnection() >> connection
            }
            def connectionOperations = Mock(AbstractConnectionOperations)

        when:
            new OracleClientInfoConnectionCustomizer(dataSource, connectionOperations, null)

        then:
            1 * connection.close()
            0 * connectionOperations.addConnectionCustomizer(_)
    }

    void "a failure to restore the client info doesn't replace the failure of the operation"() {
        given:
            def restoreFailure = new SQLClientInfoException()
            def operationFailure = new IllegalStateException("operation")
            def status = statusOfConnectionFailingToRestore(restoreFailure)

        when:
            newCustomizer().intercept({ throw operationFailure } as Function).apply(status)

        then:
            def e = thrown(IllegalStateException)
            e.is(operationFailure)
            e.suppressed.length == 1
            e.suppressed[0].cause.is(restoreFailure)
    }

    void "the client info is restored when the operation throws a checked exception"() {
        given:
            def oldInfo = new Properties()
            oldInfo.setProperty("OCSID.ACTION", "previous")
            def connection = Mock(Connection) {
                getClientInfo() >> oldInfo
            }
            def status = new DefaultConnectionStatus<>(connection, ConnectionDefinition.DEFAULT, true, null)
            // An undeclared checked exception, as thrown by a Kotlin JDBC callback
            def operationFailure = new SQLException("operation")

        when:
            newCustomizer().intercept(throwing(operationFailure)).apply(status)

        then:
            1 * connection.setClientInfo(oldInfo)

        and:
            def e = thrown(SQLException)
            e.is(operationFailure)
            e.suppressed.length == 0
    }

    void "a failure to restore the client info doesn't replace a checked exception of the operation"() {
        given:
            def restoreFailure = new SQLClientInfoException()
            def operationFailure = new SQLException("operation")
            def status = statusOfConnectionFailingToRestore(restoreFailure)

        when:
            newCustomizer().intercept(throwing(operationFailure)).apply(status)

        then:
            def e = thrown(SQLException)
            e.is(operationFailure)
            e.suppressed.length == 1
            e.suppressed[0].cause.is(restoreFailure)
    }

    void "a failure to restore the client info fails a successful operation"() {
        given:
            def restoreFailure = new SQLClientInfoException()
            def status = statusOfConnectionFailingToRestore(restoreFailure)

        when:
            newCustomizer().intercept({ "result" } as Function).apply(status)

        then:
            def e = thrown(RuntimeException)
            e.cause.is(restoreFailure)
    }

    /**
     * An operation compiled as a class: it throws the checked exception without wrapping it, as a Kotlin callback does.
     */
    private static Function<Object, Object> throwing(Exception failure) {
        return new Function<Object, Object>() {
            @Override
            Object apply(Object o) {
                throw failure
            }
        }
    }

    private OracleClientInfoConnectionCustomizer newCustomizer() {
        def metaData = Mock(DatabaseMetaData) {
            getDatabaseProductName() >> "Oracle"
        }
        def connection = Mock(Connection) {
            getMetaData() >> metaData
        }
        def dataSource = Mock(DataSource) {
            getConnection() >> connection
        }
        return new OracleClientInfoConnectionCustomizer(dataSource, Mock(AbstractConnectionOperations), null)
    }

    private DefaultConnectionStatus<Connection> statusOfConnectionFailingToRestore(SQLClientInfoException restoreFailure) {
        def connection = Mock(Connection) {
            getClientInfo() >> new Properties()
            setClientInfo(_ as Properties) >> { throw restoreFailure }
        }
        return new DefaultConnectionStatus<>(connection, ConnectionDefinition.DEFAULT, true, null)
    }
}
