package io.micronaut.data.connection.jdbc.support

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.micronaut.data.connection.ConnectionOperations
import io.micronaut.data.connection.ConnectionStatus
import io.micronaut.data.connection.ConnectionSynchronization
import io.micronaut.data.connection.exceptions.ConnectionException
import io.micronaut.data.connection.support.AbstractConnectionOperations
import io.micronaut.inject.qualifiers.Qualifiers
import jakarta.inject.Singleton
import oracle.jdbc.OracleConnection
import spock.lang.Specification

import javax.sql.DataSource
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.CopyOnWriteArrayList

class RequestBoundaryConnectionCustomizerSpec extends Specification {

    AbstractConnectionOperations<Connection> connectionOperations = Mock()

    void "a request begins when a connection is opened and ends before it is closed"() {
        given:
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, true)
        Connection connection = Mock()
        ConnectionSynchronization synchronization = null
        ConnectionStatus<Connection> status = Stub() {
            getConnection() >> connection
            registerSynchronization(_) >> { ConnectionSynchronization s -> synchronization = s }
        }

        when:
        customizer.connectionOpened(status)

        then:
        1 * connection.beginRequest()
        0 * connection.endRequest()

        when:
        synchronization.beforeClosed()

        then:
        1 * connection.endRequest()
    }

    void "a failure to begin the request fails the connection"() {
        given:
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, true)
        Connection connection = Mock() {
            beginRequest() >> { throw new SQLException("no") }
        }
        ConnectionStatus<Connection> status = Stub() {
            getConnection() >> connection
        }

        when:
        customizer.connectionOpened(status)

        then:
        thrown(ConnectionException)
    }

    void "a DRCP connection releases the pooled server after the request, even when ending it fails"() {
        given:
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, true)
        OracleConnection connection = Mock()

        when:
        customizer.endRequest(connection)

        then:
        1 * connection.endRequest() >> { if (endFails) throw new SQLException("end failed") }

        then:
        1 * connection.isWrapperFor(OracleConnection) >> true
        1 * connection.unwrap(OracleConnection) >> connection
        1 * connection.isDRCPEnabled() >> true

        then:
        1 * connection.unwrap(OracleConnection) >> connection
        1 * connection.detachServerConnection(null)
        0 * connection.attachServerConnection()

        where:
        endFails << [false, true]
    }

    void "the data source is probed for DRCP once, on the first connection that is closed"() {
        given:
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, true)
        OracleConnection first = Mock()
        OracleConnection second = Mock()

        when:
        customizer.endRequest(first)

        then:
        1 * first.endRequest()
        1 * first.isWrapperFor(OracleConnection) >> true
        2 * first.unwrap(OracleConnection) >> first
        1 * first.isDRCPEnabled() >> true
        1 * first.detachServerConnection(null)

        when:
        customizer.endRequest(second)

        then:
        1 * second.endRequest()
        0 * second.isWrapperFor(_)
        0 * second.isDRCPEnabled()
        1 * second.unwrap(OracleConnection) >> second
        1 * second.detachServerConnection(null)
    }

    void "a data source without DRCP is probed once and its connections are not released"() {
        given:
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, true)
        OracleConnection oracle = Mock()
        Connection other = Mock()
        Connection probed = oracleDataSource ? oracle : other

        when:
        customizer.endRequest(probed)

        then:
        1 * probed.endRequest()
        1 * probed.isWrapperFor(OracleConnection) >> oracleDataSource
        (oracleDataSource ? 1 : 0) * oracle.unwrap(OracleConnection) >> oracle
        (oracleDataSource ? 1 : 0) * oracle.isDRCPEnabled() >> false
        0 * oracle.detachServerConnection(_)

        when:
        customizer.endRequest(probed)
        customizer.endRequest(probed)

        then:
        2 * probed.endRequest()
        0 * probed._

        where:
        oracleDataSource << [true, false]
    }

    void "a data source that is not a known pool is probed on every connection"() {
        given: "a routing data source that returns a non-DRCP connection, then a DRCP one"
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, false)
        OracleConnection withoutDrcp = Mock()
        OracleConnection withDrcp = Mock()

        when:
        customizer.endRequest(withoutDrcp)

        then:
        1 * withoutDrcp.isWrapperFor(OracleConnection) >> true
        1 * withoutDrcp.unwrap(OracleConnection) >> withoutDrcp
        1 * withoutDrcp.isDRCPEnabled() >> false
        0 * withoutDrcp.detachServerConnection(_)

        when:
        customizer.endRequest(withDrcp)

        then:
        1 * withDrcp.isWrapperFor(OracleConnection) >> true
        2 * withDrcp.unwrap(OracleConnection) >> withDrcp
        1 * withDrcp.isDRCPEnabled() >> true
        1 * withDrcp.detachServerConnection(null)
    }

    void "the DRCP detection is cached only for known connection pools"() {
        given:
        ApplicationContext context = ApplicationContext.run(h2(default: true))
        def customizer = context.getBean(RequestBoundaryConnectionCustomizer)

        expect: "the Tomcat JDBC pool of the test opens all its connections the same way"
        customizer.@cacheDrcp

        and:
        !RequestBoundaryConnectionCustomizer.isSingleTarget(Stub(DataSource))

        cleanup:
        context.close()
    }

    void "a failed DRCP probe is tried again on the next connection"() {
        given:
        def customizer = new RequestBoundaryConnectionCustomizer(connectionOperations, true)
        OracleConnection connection = Mock()

        when:
        customizer.endRequest(connection)

        then:
        1 * connection.endRequest()
        1 * connection.isWrapperFor(OracleConnection) >> { throw new SQLException("closed") }
        0 * connection.detachServerConnection(_)

        when:
        customizer.endRequest(connection)

        then:
        1 * connection.endRequest()
        1 * connection.isWrapperFor(OracleConnection) >> true
        2 * connection.unwrap(OracleConnection) >> connection
        1 * connection.isDRCPEnabled() >> true
        1 * connection.detachServerConnection(null)
    }

    void "the request covers the whole use of the connection, including its read-only setting"() {
        given:
        ApplicationContext context = ApplicationContext.run(h2(default: true) + ['spec.name': 'RequestBoundaryConnectionCustomizerSpec'])
        ConnectionOperations<Connection> operations = context.getBean(ConnectionOperations)
        List<String> calls = context.getBean(RecordingDataSourceListener).calls

        when:
        operations.executeRead(status -> status.connection.isValid(1))

        then:
        calls == ['beginRequest', 'setReadOnly(true)', 'isValid', 'setReadOnly(false)', 'endRequest', 'close']

        cleanup:
        context.close()
    }

    void "each data source that enables request boundaries gets the customizer"() {
        given:
        ApplicationContext context = ApplicationContext.run(h2(settings))

        expect:
        names.every { context.findBean(RequestBoundaryConnectionCustomizer, Qualifiers.byName(it)).present }
        context.getBeansOfType(RequestBoundaryConnectionCustomizer).size() == names.size()

        cleanup:
        context.close()

        where:
        settings                       | names
        [default: true, other: true]   | ['default', 'other']
        [other: true]                  | ['other']
        [default: false, other: true]  | ['other']
        [default: true]                | ['default']
        [default: false, other: false] | []
    }

    void "the request helpers work without the Oracle JDBC driver"() {
        given: "a class loader without ojdbc"
        List<URL> urls = System.getProperty('java.class.path').split(File.pathSeparator)
                .findAll { !it.contains('ojdbc') }
                .collect { new File(it).toURI().toURL() }
        URLClassLoader loader = new URLClassLoader(urls as URL[], ClassLoader.platformClassLoader)
        Class<?> customizerType = loader.loadClass(RequestBoundaryConnectionCustomizer.name)
        Object customizer = newCustomizer(loader, customizerType)
        List<String> calls = []
        Connection connection = recording(calls)

        expect:
        !loader.getResource('oracle/jdbc/OracleConnection.class')

        when:
        invoke(customizerType, null, 'beginRequest', connection)
        invoke(customizerType, customizer, 'endRequest', connection)
        invoke(customizerType, customizer, 'endRequest', connection)

        then:
        calls == ['beginRequest', 'endRequest', 'endRequest']

        cleanup:
        loader?.close()
    }

    private static void invoke(Class<?> type, Object target, String name, Connection connection) {
        Method method = type.getDeclaredMethod(name, Connection)
        method.accessible = true
        try {
            method.invoke(target, connection)
        } catch (InvocationTargetException e) {
            throw e.cause
        }
    }

    private static Object newCustomizer(ClassLoader loader, Class<?> customizerType) {
        Class<?> operationsType = loader.loadClass('io.micronaut.data.connection.jdbc.operations.DefaultDataSourceConnectionOperations')
        def operationsConstructor = operationsType.getDeclaredConstructor(DataSource)
        operationsConstructor.accessible = true
        DataSource dataSource = (DataSource) Proxy.newProxyInstance(DataSource.classLoader, [DataSource] as Class[], { proxy, Method method, Object[] args ->
            throw new UnsupportedOperationException(method.name)
        } as InvocationHandler)
        Object operations = operationsConstructor.newInstance(dataSource)
        def constructor = customizerType.getDeclaredConstructor(loader.loadClass(AbstractConnectionOperations.name), boolean)
        constructor.accessible = true
        return constructor.newInstance(operations, true)
    }

    private static Connection recording(List<String> calls) {
        return (Connection) Proxy.newProxyInstance(Connection.classLoader, [Connection] as Class[], { proxy, Method method, Object[] args ->
            calls << method.name
            return method.returnType == boolean.class ? false : null
        } as InvocationHandler)
    }

    private static Map<String, Object> h2(Map<String, Boolean> requestBoundaries) {
        Map<String, Object> properties = [:]
        (requestBoundaries.keySet() + 'default').each { String name ->
            properties["datasources.${name}.url".toString()] = "jdbc:h2:mem:boundaries-${name};DB_CLOSE_DELAY=-1".toString()
            properties["datasources.${name}.username".toString()] = 'sa'
            properties["datasources.${name}.password".toString()] = ''
            properties["datasources.${name}.driver-class-name".toString()] = 'org.h2.Driver'
            if (requestBoundaries.containsKey(name)) {
                properties["datasources.${name}.request-boundaries".toString()] = requestBoundaries[name]
            }
        }
        return properties
    }

    /**
     * Records the calls made on the connections of the default data source.
     */
    @Singleton
    @Requires(property = 'spec.name', value = 'RequestBoundaryConnectionCustomizerSpec')
    static class RecordingDataSourceListener implements BeanCreatedEventListener<DataSource> {

        final List<String> calls = new CopyOnWriteArrayList<>()

        @Override
        DataSource onCreated(BeanCreatedEvent<DataSource> event) {
            DataSource dataSource = event.bean
            return (DataSource) Proxy.newProxyInstance(DataSource.classLoader, [DataSource] as Class[], { proxy, Method method, Object[] args ->
                Object result = invokeOn(dataSource, method, args)
                return method.name == 'getConnection' ? recordingConnection((Connection) result) : result
            } as InvocationHandler)
        }

        private Connection recordingConnection(Connection connection) {
            return (Connection) Proxy.newProxyInstance(Connection.classLoader, [Connection] as Class[], { proxy, Method method, Object[] args ->
                if (method.name in ['beginRequest', 'endRequest', 'close', 'isValid', 'commit', 'rollback']) {
                    calls << method.name
                } else if (method.name in ['setReadOnly', 'setAutoCommit']) {
                    calls << "${method.name}(${args[0]})".toString()
                }
                return invokeOn(connection, method, args)
            } as InvocationHandler)
        }

        private static Object invokeOn(Object target, Method method, Object[] args) {
            try {
                return method.invoke(target, args)
            } catch (InvocationTargetException e) {
                throw e.cause
            }
        }
    }
}
