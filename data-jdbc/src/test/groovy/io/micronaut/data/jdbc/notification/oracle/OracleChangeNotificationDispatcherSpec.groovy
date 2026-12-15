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
package io.micronaut.data.jdbc.notification.oracle

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micronaut.context.BeanContext
import io.micronaut.core.convert.ConversionService
import io.micronaut.data.jdbc.mapper.SqlResultConsumer
import io.micronaut.data.jdbc.operations.JdbcRepositoryOperations
import io.micronaut.data.jdbc.runtime.ConnectionCallback
import io.micronaut.data.connection.ConnectionDefinition
import io.micronaut.data.connection.ConnectionOperations
import io.micronaut.data.model.runtime.PreparedQuery
import io.micronaut.data.runtime.mapper.ResultConsumer
import io.micronaut.data.runtime.operations.internal.query.BindableParametersStoredQuery
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.jdbc.notification.ChangeListenerException
import io.micronaut.data.jdbc.notification.ChangeListenerExceptionHandler
import io.micronaut.context.ApplicationContext
import io.micronaut.context.ExecutionHandleLocator
import io.micronaut.context.RuntimeBeanDefinition
import io.micronaut.data.notification.ChangeEvent
import io.micronaut.data.jdbc.notification.ChangeNotificationQueue
import io.micronaut.data.notification.ChangeOperation
import io.micronaut.data.jdbc.notification.DefaultChangeEvent
import io.micronaut.data.jdbc.notification.DeferredChangeEvent
import io.micronaut.inject.BeanDefinition
import io.micronaut.inject.ExecutableMethod
import io.micronaut.inject.ExecutionHandle
import oracle.jdbc.dcn.DatabaseChangeEvent
import oracle.jdbc.dcn.QueryChangeDescription
import oracle.jdbc.dcn.RowChangeDescription
import oracle.jdbc.dcn.TableChangeDescription
import oracle.jdbc.OracleConnection
import oracle.sql.ROWID
import org.slf4j.LoggerFactory
import spock.lang.Specification
import spock.mock.MockMakers
import java.sql.ResultSet
import java.util.function.Function
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.BiConsumer
import java.util.function.LongConsumer
import java.util.function.Supplier

class OracleChangeNotificationDispatcherSpec extends Specification {
    ConnectionOperations connectionOperations = Mock()
    List<ConnectionDefinition> connectionDefinitions = []
    boolean joinedOperationsScope


    void "reuses a lazily resolved listener execution handle across notifications"() {
        given:
        def beanContext = ApplicationContext.run()
        def executionHandleLocator = Mock(ExecutionHandleLocator)
        def bean = new Object()
        def creations = new AtomicInteger()
        def beanDefinition = RuntimeBeanDefinition.builder(Object, {
            creations.incrementAndGet()
            bean
        } as Supplier).singleton(false).build()
        beanContext.registerBeanDefinition(beanDefinition)
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> 'void onChange(ChangeEvent<Book>)'

        when:
        def dispatcher = new OracleChangeNotificationDispatcher('inventory',
            definition(beanDefinition, method, new Properties()), executionHandleLocator,
            Mock(ChangeNotificationQueue), new OracleChangeNotificationTaskTracker(), Stub(mockMaker: MockMakers.mockito, OracleChangeNotificationSubscription),
            Stub(ChangeListenerExceptionHandler))

        then:
        1 * executionHandleLocator.createExecutionHandle(beanDefinition, method) >> {
            beanContext.createExecutionHandle(beanDefinition, method)
        }
        creations.get() == 0
        0 * method.invoke(_, _)

        when:
        dispatcher.dispatchInvalidation(41L, 'first notification')
        dispatcher.dispatchInvalidation(42L, 'after registration recovery')

        then:
        2 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * executionHandleLocator.createExecutionHandle(_, _)
        creations.get() == 1

        cleanup:
        beanContext.close()
    }

    void "routes lifecycle callbacks to their handlers (#eventType)"() {
        given:
        def deregistrations = []
        def shutdowns = []
        def queries = []
        def dispatcher = dispatcher(definition(), Mock(BeanContext), Mock(LongConsumer),
                { Long id, DatabaseChangeEvent.AdditionalEventType ignored -> deregistrations << id } as BiConsumer,
                { long id -> queries << id } as LongConsumer,
                { long id -> shutdowns << id } as LongConsumer,
                { Runnable task -> task.run() } as Executor, new OracleChangeNotificationTaskTracker())
        def event = Mock(DatabaseChangeEvent)
        event.eventType >> eventType
        event.regId >> 41L
        def query = Mock(QueryChangeDescription)
        query.queryChangeEventType >> QueryChangeDescription.QueryChangeEventType.DEREG
        event.queryChangeDescription >> ([query] as QueryChangeDescription[])

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        deregistrations == (eventType == DatabaseChangeEvent.EventType.DEREG ? [41L] : [])
        shutdowns == (eventType == DatabaseChangeEvent.EventType.SHUTDOWN ? [41L] : [])
        queries == (eventType == DatabaseChangeEvent.EventType.QUERYCHANGE ? [41L] : [])

        where:
        eventType << [DatabaseChangeEvent.EventType.DEREG, DatabaseChangeEvent.EventType.SHUTDOWN,
                      DatabaseChangeEvent.EventType.QUERYCHANGE]
    }

    void "database shutdown uses effective JDBC options rather than annotation options"() {
        given:
        def properties = new Properties()
        properties.setProperty(OracleConnection.DCN_CLIENT_INIT_CONNECTION, 'true')
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> 'void onChange(ChangeEvent<Book>)'
        def recoveryRequests = []
        def dispatcher = dispatcher(definition(null, method, properties), Mock(BeanContext),
                { long ignored -> } as LongConsumer,
                { Long ignored, DatabaseChangeEvent.AdditionalEventType ignoredType -> } as BiConsumer,
                { long ignored -> } as LongConsumer,
                { long registrationId -> recoveryRequests << registrationId } as LongConsumer,
                { Runnable command -> command.run() } as Executor,
                new OracleChangeNotificationTaskTracker())
        def effective = new Properties()
        effective.putAll(properties)
        effective.setProperty(OracleConnection.NTF_QOS_RELIABLE, 'true')
        def event = Mock(DatabaseChangeEvent)
        event.eventType >> DatabaseChangeEvent.EventType.SHUTDOWN
        event.regId >> 41L

        when:
        dispatcher.configureRegistrationOptions(effective)
        dispatcher.onDatabaseChangeNotification(event)

        then:
        recoveryRequests.empty
    }

    void "lifecycle callbacks use the options configured at receipt (#reliable)"() {
        given:
        def properties = new Properties()
        properties.setProperty(OracleConnection.DCN_CLIENT_INIT_CONNECTION, 'true')
        properties.setProperty(OracleConnection.NTF_QOS_RELIABLE, reliable.toString())
        def queuedTasks = []
        def recoveryRequests = []
        def dispatcher = dispatcher(definition(null, Mock(ExecutableMethod), properties), Mock(BeanContext),
                { long ignored -> } as LongConsumer,
                { Long ignored, DatabaseChangeEvent.AdditionalEventType ignoredType -> } as BiConsumer,
                { long ignored -> } as LongConsumer,
                { long registrationId -> recoveryRequests << registrationId } as LongConsumer,
                { Runnable command -> queuedTasks << command } as Executor,
                new OracleChangeNotificationTaskTracker())
        def event = Mock(DatabaseChangeEvent)
        event.eventType >> DatabaseChangeEvent.EventType.SHUTDOWN
        event.regId >> 41L

        when:
        dispatcher.onDatabaseChangeNotification(event)
        properties.setProperty(OracleConnection.NTF_QOS_RELIABLE, (!reliable).toString())
        dispatcher.configureRegistrationOptions(properties)

        then:
        recoveryRequests == (reliable ? [] : [41L])

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        recoveryRequests == [41L]

        where:
        reliable << [false, true]
    }

    void "ignores callbacks before options are configured without queueing them"() {
        given:
        def executor = Mock(Executor)
        def event = Mock(DatabaseChangeEvent)
        def dispatcher = new OracleChangeNotificationDispatcher(
                'inventory', definition(null, Mock(ExecutableMethod), new Properties()), Mock(BeanContext),
                notificationQueue(executor), new OracleChangeNotificationTaskTracker(), Stub(mockMaker: MockMakers.mockito, OracleChangeNotificationSubscription),
            Stub(ChangeListenerExceptionHandler))

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        0 * executor._
        0 * event._
    }

    void "does not dispatch #eventType as a row change"() {
        given:
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> eventType
        def dispatcher = dispatcher()

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        0 * event.getTableChangeDescription()
        0 * event.getQueryChangeDescription()

        where:
        eventType << [DatabaseChangeEvent.EventType.SHUTDOWN_ANY, DatabaseChangeEvent.EventType.STARTUP]
    }

    void "database shutdown delegates retries only for reliable client-initiated notifications"() {
        given:
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def properties = new Properties()
        properties.setProperty(OracleConnection.NTF_QOS_RELIABLE, reliableNotifications.toString())
        properties.setProperty(OracleConnection.DCN_CLIENT_INIT_CONNECTION, clientInitiatedConnection.toString())
        def definition = definition(null, method, properties)
        def recoveryRequests = []
        def dispatcher = dispatcher(definition, Mock(BeanContext),
                { long ignored -> } as LongConsumer,
                { Long ignored, DatabaseChangeEvent.AdditionalEventType ignoredType -> } as BiConsumer,
                { long ignored -> } as LongConsumer,
                { long failed -> recoveryRequests << failed } as LongConsumer,
                { Runnable command -> command.run() } as Executor,
                new OracleChangeNotificationTaskTracker())
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.SHUTDOWN
        event.getRegId() >> 41L

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        recoveryRequests == (driverReconnectRetryEnabled ? [] : [41L])
        0 * method.invoke(_, _)
        0 * event.getTableChangeDescription()

        where:
        reliableNotifications | clientInitiatedConnection | driverReconnectRetryEnabled
        false                 | false                     | false
        true                  | false                     | false
        false                 | true                      | false
        true                  | true                      | true
    }

    void "removes a registration when Oracle reports registration deregistration"() {
        given:
        def registrationPurgedHandler = Mock(LongConsumer)
        def deregistrationHandler = Mock(BiConsumer)
        def queryDeregistrationHandler = Mock(LongConsumer)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.DEREG
        event.getAdditionalEventType() >> DatabaseChangeEvent.AdditionalEventType.TIMEOUT
        event.getRegId() >> 41L
        def dispatcher = dispatcher(definition(), Mock(BeanContext),
                registrationPurgedHandler, deregistrationHandler, queryDeregistrationHandler)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * deregistrationHandler.accept(41L, DatabaseChangeEvent.AdditionalEventType.TIMEOUT)
        0 * registrationPurgedHandler.accept(_)
        0 * queryDeregistrationHandler.accept(_)
        0 * event.getTableChangeDescription()
    }

    void "unregisters the enclosing registration when Oracle deregisters its listener query"() {
        given:
        def registrationPurgedHandler = Mock(LongConsumer)
        def deregistrationHandler = Mock(BiConsumer)
        def queryDeregistrationHandler = Mock(LongConsumer)
        def query = Mock(QueryChangeDescription)
        query.getQueryId() >> 7L
        query.getQueryChangeEventType() >> QueryChangeDescription.QueryChangeEventType.DEREG
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.QUERYCHANGE
        event.getRegId() >> 42L
        event.getTableChangeDescription() >> null
        event.getQueryChangeDescription() >> ([query] as QueryChangeDescription[])
        def dispatcher = dispatcher(definition(), Mock(BeanContext),
                registrationPurgedHandler, deregistrationHandler, queryDeregistrationHandler)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * queryDeregistrationHandler.accept(42L)
        0 * registrationPurgedHandler.accept(_)
        0 * deregistrationHandler.accept(_, _)
        0 * query.getTableChangeDescription()
    }

    void "forwards each registration deregistration reason without dispatching changes"() {
        given:
        def deregistrationHandler = Mock(BiConsumer)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.DEREG
        event.getAdditionalEventType() >> reason
        event.getRegId() >> 43L
        def dispatcher = dispatcher(definition(), Mock(BeanContext),
                Mock(LongConsumer), deregistrationHandler, Mock(LongConsumer))

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * deregistrationHandler.accept(43L, reason)
        0 * event.getTableChangeDescription()

        where:
        reason << [DatabaseChangeEvent.AdditionalEventType.NONE, DatabaseChangeEvent.AdditionalEventType.GROUPING]
    }

    void "registration purge is reported before an #eventType notification is dispatched"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def properties = new Properties()
        properties.setProperty(OracleConnection.NTF_QOS_PURGE_ON_NTFN, "true")
        def sequence = []
        def purgeHandler = { long ignored -> sequence << "purged" } as LongConsumer
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> eventType
        event.getTableChangeDescription() >> null
        event.getQueryChangeDescription() >> ([] as QueryChangeDescription[])
        def listenerDefinition = definition(beanDefinition, method, properties)
        def dispatcher = dispatcher(listenerDefinition, beanContext, purgeHandler,
                Mock(BiConsumer), Mock(LongConsumer), { Runnable command -> command.run() } as Executor,
                new OracleChangeNotificationTaskTracker())

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments ->
            sequence << "listener"
            isInvalidation(arguments)
        })
        sequence == ["purged", "listener"]

        where:
        eventType << [DatabaseChangeEvent.EventType.OBJCHANGE, DatabaseChangeEvent.EventType.QUERYCHANGE]
    }

    void "one-shot registration timeout is handled as deregistration rather than purge"() {
        given:
        def properties = new Properties()
        properties.setProperty(OracleConnection.NTF_QOS_PURGE_ON_NTFN, "true")
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def purgeHandler = Mock(LongConsumer)
        def deregistrationHandler = Mock(BiConsumer)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.DEREG
        event.getAdditionalEventType() >> DatabaseChangeEvent.AdditionalEventType.TIMEOUT
        event.getRegId() >> 45L
        def dispatcher = dispatcher(definition(null, method, properties), Mock(BeanContext),
                purgeHandler, deregistrationHandler, Mock(LongConsumer))

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * deregistrationHandler.accept(45L, DatabaseChangeEvent.AdditionalEventType.TIMEOUT)
        0 * purgeHandler.accept(_)
        0 * event.getTableChangeDescription()
    }

    void "one-shot registration does not purge on #eventType"() {
        given:
        def properties = new Properties()
        properties.setProperty(OracleConnection.NTF_QOS_PURGE_ON_NTFN, "true")
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def purgeHandler = Mock(LongConsumer)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> eventType
        def dispatcher = dispatcher(definition(null, method, properties), Mock(BeanContext),
                purgeHandler, Mock(BiConsumer), Mock(LongConsumer))

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        0 * purgeHandler.accept(_)
        0 * event.getTableChangeDescription()

        where:
        eventType << [DatabaseChangeEvent.EventType.STARTUP,
                      DatabaseChangeEvent.EventType.SHUTDOWN,
                      DatabaseChangeEvent.EventType.SHUTDOWN_ANY]
    }

    void "one-shot query deregistration does not suppress query cleanup"() {
        given:
        def properties = new Properties()
        properties.setProperty(OracleConnection.NTF_QOS_PURGE_ON_NTFN, "true")
        properties.setProperty(OracleConnection.DCN_QUERY_CHANGE_NOTIFICATION, "true")
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def purgeHandler = Mock(LongConsumer)
        def queryDeregistrationHandler = Mock(LongConsumer)
        def query = Mock(QueryChangeDescription)
        query.getQueryChangeEventType() >> QueryChangeDescription.QueryChangeEventType.DEREG
        query.getQueryId() >> 18L
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.QUERYCHANGE
        event.getRegId() >> 46L
        event.getQueryChangeDescription() >> ([query] as QueryChangeDescription[])
        def dispatcher = dispatcher(definition(null, method, properties), Mock(BeanContext),
                purgeHandler, Mock(BiConsumer), queryDeregistrationHandler)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * queryDeregistrationHandler.accept(46L)
        0 * purgeHandler.accept(_)
    }

    void "query deregistration takes precedence over row details (#withTableDetails)"() {
        given:
        def queryDeregistrationHandler = Mock(LongConsumer)
        def changedQuery = Mock(QueryChangeDescription)
        changedQuery.getQueryChangeEventType() >> QueryChangeDescription.QueryChangeEventType.QUERYCHANGE
        def deregisteredQuery = Mock(QueryChangeDescription)
        deregisteredQuery.getQueryId() >> 17L
        deregisteredQuery.getQueryChangeEventType() >> QueryChangeDescription.QueryChangeEventType.DEREG
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.QUERYCHANGE
        event.getTableChangeDescription() >> (withTableDetails ? [Mock(TableChangeDescription)] as TableChangeDescription[] : null)
        event.getQueryChangeDescription() >> ([changedQuery, deregisteredQuery] as QueryChangeDescription[])
        event.getRegId() >> 44L
        def dispatcher = dispatcher(definition(), Mock(BeanContext), Mock(LongConsumer),
                Mock(BiConsumer), queryDeregistrationHandler)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * queryDeregistrationHandler.accept(44L)
        0 * changedQuery.getTableChangeDescription()
        0 * event.getTableChangeDescription()

        where:
        withTableDetails << [false, true]
    }

    void "dispatches one invalidation when a query notification has no query descriptions"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.QUERYCHANGE
        event.getTableChangeDescription() >> null
        event.getQueryChangeDescription() >> queries
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })

        where:
        queries << [null, [] as QueryChangeDescription[]]
    }

    void "invalidates an unmatched table and warns only for OCN (QRCN=#queryChangeNotification)"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> 'void onChange(ChangeEvent<Book>)'
        def properties = new Properties()
        properties.setProperty(OracleConnection.DCN_QUERY_CHANGE_NOTIFICATION, queryChangeNotification.toString())
        Logger logger = LoggerFactory.getLogger(OracleChangeNotificationDispatcher) as Logger
        def previousLevel = logger.level
        def appender = new ListAppender<ILoggingEvent>()
        appender.start()
        logger.level = Level.WARN
        logger.addAppender(appender)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> 'APP.OTHER_TABLE'
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.UPDATE)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def dispatcher = dispatcher(definition(beanDefinition, method, properties), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * table.getRowChangeDescription()
        def warnings = appender.list.findAll { it.level == Level.WARN }
        warnings.size() == (queryChangeNotification ? 0 : 1)
        warnings.every {
            it.formattedMessage.contains('APP.OTHER_TABLE') &&
                    it.formattedMessage.contains('mapped table [BOOK]') &&
                    it.formattedMessage.contains('datasource [inventory]') &&
                    it.formattedMessage.contains('void onChange(ChangeEvent<Book>)')
        }

        cleanup:
        logger.detachAppender(appender)
        logger.level = previousLevel
        appender.stop()

        where:
        queryChangeNotification << [false, true]
    }

    void "dispatches raw Oracle table name #reportedName as row changes (QRCN=#queryChangeNotification)"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> 'void onChange(ChangeEvent<Book>)'
        def properties = new Properties()
        properties.setProperty(OracleConnection.DCN_QUERY_CHANGE_NOTIFICATION, queryChangeNotification.toString())
        def definition = new OracleChangeListenerDefinition(beanDefinition, method,
                OracleTableIdentifier.parse(mappedName), 'SELECT * FROM ' + mappedName, null, properties)
        def rowId = Mock(ROWID)
        rowId.stringValue() >> 'AAEH7kAAEAAABv3AAA'
        def row = Mock(RowChangeDescription)
        row.getRowid() >> rowId
        row.getRowOperations() >> EnumSet.of(RowChangeDescription.RowOperation.DELETE)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> reportedName
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.DELETE)
        table.getRowChangeDescription() >> ([row] as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        if (queryChangeNotification) {
            def query = Mock(QueryChangeDescription)
            query.getTableChangeDescription() >> ([table] as TableChangeDescription[])
            event.getEventType() >> DatabaseChangeEvent.EventType.QUERYCHANGE
            event.getQueryChangeDescription() >> ([query] as QueryChangeDescription[])
        } else {
            event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
            event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        }
        def dispatcher = dispatcher(definition, beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments ->
            ChangeEvent<?> change = eventArgument(arguments)
            def metadata = change.metadata(OracleChangeEventMetadata).orElseThrow()
            change.operation() == ChangeOperation.DELETE &&
                    metadata.rowId() == 'AAEH7kAAEAAABv3AAA' &&
                    metadata.schema() == expectedSchema &&
                    metadata.table() == expectedTable
        })

        where:
        mappedName           | reportedName     | queryChangeNotification | expectedSchema | expectedTable
        'BOOK'               | 'BOOK'           | false                   | null           | 'BOOK'
        'BOOK'               | 'BOOK'           | true                    | null           | 'BOOK'
        'BOOK'               | 'ARCHIVE.BOOK'   | false                   | 'ARCHIVE'      | 'BOOK'
        'BOOK'               | 'ARCHIVE.BOOK'   | true                    | 'ARCHIVE'      | 'BOOK'
        '"APP"."BOOK.ITEMS"' | 'APP.BOOK.ITEMS' | false                   | 'APP'          | 'BOOK.ITEMS'
        '"APP"."BOOK.ITEMS"' | 'APP.BOOK.ITEMS' | true                    | 'APP'          | 'BOOK.ITEMS'
        '"APP"."MY BOOK"'    | 'APP.MY BOOK'    | false                   | 'APP'          | 'MY BOOK'
        '"APP"."MY BOOK"'    | 'APP.MY BOOK'    | true                    | 'APP'          | 'MY BOOK'
        '"App"."Book.Items"' | 'App.Book.Items' | false                   | 'App'          | 'Book.Items'
        '"App"."Book.Items"' | 'App.Book.Items' | true                    | 'App'          | 'Book.Items'
        '"APP"."A""B"'       | 'APP.A"B'        | false                   | 'APP'          | 'A"B'
        '"APP"."A""B"'       | 'APP.A"B'        | true                    | 'APP'          | 'A"B'
    }

    void "invalidates the complete notification when another table does not match"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> 'void onChange(ChangeEvent<Book>)'
        def rowId = Mock(ROWID)
        def row = Mock(RowChangeDescription)
        row.getRowid() >> rowId
        row.getRowOperations() >> EnumSet.of(RowChangeDescription.RowOperation.DELETE)
        def matched = Mock(TableChangeDescription)
        matched.getTableName() >> 'APP.BOOK'
        matched.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.DELETE)
        matched.getRowChangeDescription() >> ([row] as RowChangeDescription[])
        def unmatched = Mock(TableChangeDescription)
        unmatched.getTableName() >> 'APP.UNRELATED'
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([matched, unmatched] as TableChangeDescription[])
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * rowId.stringValue()
        0 * unmatched.getRowChangeDescription()
    }

    void "dispatches row operations with their ROWID metadata"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def rowId = Mock(ROWID)
        rowId.stringValue() >> "AAEH7kAAEAAABv3AAA"
        def row = Mock(RowChangeDescription)
        row.getRowid() >> rowId
        row.getRowOperations() >> EnumSet.of(RowChangeDescription.RowOperation.INSERT,
                RowChangeDescription.RowOperation.UPDATE, RowChangeDescription.RowOperation.DELETE)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.UPDATE)
        table.getRowChangeDescription() >> ([row] as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def operations = []
        def metadataRowIds = []
        def schemas = []
        def tables = []
        method.invoke(bean, _) >> { Object[] arguments ->
            ChangeEvent<?> changeEvent = eventArgument(arguments)
            operations << changeEvent.operation()
            def metadata = changeEvent.metadata(OracleChangeEventMetadata).orElseThrow()
            metadataRowIds << metadata.rowId()
            schemas << metadata.schema()
            tables << metadata.table()
            null
        }
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        operations == [ChangeOperation.INSERT, ChangeOperation.UPDATE, ChangeOperation.DELETE]
        metadataRowIds == ["AAEH7kAAEAAABv3AAA"] * 3
        schemas == [null] * 3
        tables == ['BOOK'] * 3
    }

    void "uses an empty entity for deletes and defers loading for inserts and updates"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def rowId = Mock(ROWID)
        rowId.stringValue() >> "AAEH7kAAEAAABv3AAA"
        def row = Mock(RowChangeDescription)
        row.getRowid() >> rowId
        row.getRowOperations() >> EnumSet.of(rowOperation)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.UPDATE)
        table.getRowChangeDescription() >> ([row] as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def events = []
        method.invoke(bean, _) >> { Object[] arguments ->
            ChangeEvent<?> changeEvent = eventArgument(arguments)
            events << changeEvent
            assert changeEvent.metadata(OracleChangeEventMetadata).get().rowId() == "AAEH7kAAEAAABv3AAA"
            assert changeOperation == ChangeOperation.DELETE
                    ? changeEvent instanceof DefaultChangeEvent && changeEvent.entity().isEmpty()
                    : changeEvent instanceof DeferredChangeEvent
            null
        }
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        events.size() == 1

        where:
        rowOperation << [RowChangeDescription.RowOperation.INSERT, RowChangeDescription.RowOperation.UPDATE,
                         RowChangeDescription.RowOperation.DELETE]
        changeOperation << [ChangeOperation.INSERT, ChangeOperation.UPDATE, ChangeOperation.DELETE]
    }

    void "loads the entities of a multi-row notification with one batched ROWID query"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<LoaderBook>)"
        def rowIds = ['AAEH7kAAEAAABv3AAA', 'AAEH7kAAEAAABv3AAB', 'AAEH7kAAEAAABv3AAC']
        def rows = rowIds.withIndex().collect { String value, int index ->
            def rowId = Mock(ROWID)
            rowId.stringValue() >> value
            def row = Mock(RowChangeDescription)
            row.getRowid() >> rowId
            row.getRowOperations() >> EnumSet.of(index == 2 ? RowChangeDescription.RowOperation.DELETE
                    : index == 0 ? RowChangeDescription.RowOperation.INSERT : RowChangeDescription.RowOperation.UPDATE)
            row
        }
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.UPDATE)
        table.getRowChangeDescription() >> (rows as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def operations = Mock(JdbcRepositoryOperations)
        operations.getEntity(OracleChangeListenerEntityLoaderSpec.LoaderBook) >> new RuntimePersistentEntity<>(OracleChangeListenerEntityLoaderSpec.LoaderBook)
        operations.conversionService >> ConversionService.SHARED
        def statements = recordStatements(operations, [:])
        def loader = new OracleChangeListenerEntityLoader<>(operations, reloadConnection(), OracleChangeListenerEntityLoaderSpec.LoaderBook,
                'SELECT book_."ID",book_."TITLE" FROM "BOOK" book_ WHERE (ROWID = ?)')
        def definition = new OracleChangeListenerDefinition(beanDefinition, method, OracleTableIdentifier.parse("BOOK"),
                "SELECT * FROM BOOK", loader, new Properties())
        def dispatched = []
        method.invoke(bean, _) >> { Object[] arguments ->
            ChangeEvent<?> changeEvent = eventArgument(arguments)
            if (changeEvent instanceof DeferredChangeEvent) {
                changeEvent.materialize()
            }
            dispatched << changeEvent.operation()
            null
        }
        def dispatcher = dispatcher(definition, beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        dispatched == [ChangeOperation.INSERT, ChangeOperation.UPDATE, ChangeOperation.DELETE]
        statements.size() == 1
        statements[0].sql.contains('ROWID IN (?,?)')
        statements[0].boundRowIds == rowIds.take(2)
        // Rows missing from the batch result are reloaded individually, like an unbatched reload.
        2 * operations.findOne(_) >> null
    }

    void "reports listener failures and continues dispatching rows (handler throws=#handlerThrows)"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def firstRowId = Mock(ROWID)
        firstRowId.stringValue() >> "AAEH7kAAEAAABv3AAA"
        def secondRowId = Mock(ROWID)
        secondRowId.stringValue() >> "AAEH7kAAEAAABv3AAB"
        def firstRow = Mock(RowChangeDescription)
        firstRow.getRowid() >> firstRowId
        firstRow.getRowOperations() >> EnumSet.of(RowChangeDescription.RowOperation.DELETE)
        def secondRow = Mock(RowChangeDescription)
        secondRow.getRowid() >> secondRowId
        secondRow.getRowOperations() >> EnumSet.of(RowChangeDescription.RowOperation.DELETE)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.DELETE)
        table.getRowChangeDescription() >> ([firstRow, secondRow] as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def invokedRowIds = []
        def listenerFailure = new IllegalStateException('listener failure')
        def exceptionHandler = Mock(ChangeListenerExceptionHandler)
        method.invoke(bean, _) >> { Object[] arguments ->
            String rowId = eventArgument(arguments).metadata(OracleChangeEventMetadata).get().rowId()
            invokedRowIds << rowId
            if (invokedRowIds.size() == 1) {
                throw listenerFailure
            }
            null
        }
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext, exceptionHandler)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        noExceptionThrown()
        invokedRowIds == ["AAEH7kAAEAAABv3AAA", "AAEH7kAAEAAABv3AAB"]
        1 * exceptionHandler.handle({ ChangeListenerException failure ->
            failure.cause.is(listenerFailure) &&
                failure.dataSourceName == 'inventory' &&
                failure.listenerMethod.is(method) &&
                failure.event.operation() == ChangeOperation.DELETE &&
                failure.event.metadata(OracleChangeEventMetadata).orElseThrow().rowId() == 'AAEH7kAAEAAABv3AAA' &&
                failure.message.contains('table [BOOK]') && failure.message.contains('ROWID [AAEH7kAAEAAABv3AAA]')
        }) >> {
            if (handlerThrows) {
                throw new IllegalStateException('exception handler failure')
            }
        }

        where:
        handlerThrows << [false, true]
    }

    void "reports #operation listener failures without row metadata"() {
        given:
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> 'void onChange(ChangeEvent<Book>)'
        def listenerFailure = new IllegalStateException('listener failure')
        method.invoke(_, _) >> { throw listenerFailure }
        def exceptionHandler = Mock(ChangeListenerExceptionHandler)
        def dispatcher = dispatcher(definition(null, method, new Properties()), Mock(BeanContext), exceptionHandler)

        when:
        dispatcher.enqueueLifecycleEvent(41L, operation, 'test', { true })

        then:
        1 * exceptionHandler.handle({ ChangeListenerException failure ->
            failure.cause.is(listenerFailure) && failure.listenerMethod.is(method) &&
                failure.event.operation() == operation && failure.event.metadata(OracleChangeEventMetadata).isEmpty() &&
                failure.message.contains('ROWID unavailable')
        })

        where:
        operation << [ChangeOperation.INVALIDATE, ChangeOperation.TERMINATED]
    }

    void "driver lifecycle handling bypasses the listener queue"() {
        given:
        def executor = Mock(Executor)
        def handler = Mock(BiConsumer)
        def dispatcher = dispatcher(definition(), Mock(BeanContext), Mock(LongConsumer), handler,
                Mock(LongConsumer), Mock(LongConsumer), executor, new OracleChangeNotificationTaskTracker())
        def event = Mock(DatabaseChangeEvent)
        event.eventType >> DatabaseChangeEvent.EventType.DEREG
        event.regId >> 41L

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * handler.accept(41L, _)
        0 * executor._
    }

    void "discards a queued recovery notification that is no longer relevant"() {
        given:
        List<Runnable> queued = []
        def method = Mock(ExecutableMethod)
        def tracker = new OracleChangeNotificationTaskTracker()
        def dispatcher = dispatcher(definition(null, method, new Properties()), Mock(BeanContext), Mock(LongConsumer),
                Mock(BiConsumer), Mock(LongConsumer), Mock(LongConsumer),
                { Runnable task -> queued.add(task) } as Executor, tracker)
        def current = new AtomicBoolean(true)

        when:
        dispatcher.enqueueLifecycleEvent(41L, ChangeOperation.INVALIDATE, 'after recovery', { current.get() })
        current.set(false)
        queued.remove(0).run()

        then:
        queued.empty
        0 * method.invoke(_, _)
        tracker.shutdownGracefully().toCompletableFuture().isDone()
    }

    void "ignores callbacks after graceful shutdown starts"() {
        given:
        def taskTracker = new OracleChangeNotificationTaskTracker()
        taskTracker.shutdownGracefully().toCompletableFuture().join()
        def event = Mock(DatabaseChangeEvent)
        def dispatcher = dispatcher(definition(), Mock(BeanContext), Mock(LongConsumer),
                Mock(BiConsumer), Mock(LongConsumer), { Runnable command -> command.run() } as Executor, taskTracker)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        0 * event.getEventType()
    }

    void "does not wait for queued callbacks during graceful shutdown"() {
        given:
        def taskTracker = new OracleChangeNotificationTaskTracker()
        List<Runnable> queued = []
        def shutdownRequests = []
        Executor executor = { Runnable command -> queued << command } as Executor
        def method = Mock(ExecutableMethod)
        def dispatcher = dispatcher(definition(null, method, new Properties()), Mock(BeanContext), Mock(LongConsumer),
                Mock(BiConsumer), Mock(LongConsumer),
                { long registrationId -> shutdownRequests << registrationId } as LongConsumer,
                executor, taskTracker)
        def event = Mock(DatabaseChangeEvent)
        event.eventType >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.regId >> 41L

        when:
        dispatcher.onDatabaseChangeNotification(event)
        def completion = taskTracker.shutdownGracefully().toCompletableFuture()

        then:
        queued.size() == 1
        completion.done

        when:
        queued.first().run()

        then:
        0 * method.invoke(_, _)
        shutdownRequests.empty
        taskTracker.reportActiveTasks().getAsLong() == 0L
    }

    void "waits for a callback that started before graceful shutdown"() {
        given:
        def taskTracker = new OracleChangeNotificationTaskTracker()
        def completionDuringDispatch
        boolean runningTaskWasCounted = false
        def dispatcher = dispatcher(definition(), Mock(BeanContext), Mock(LongConsumer),
                Mock(BiConsumer), Mock(LongConsumer),
                { long ignored ->
                    completionDuringDispatch = taskTracker.shutdownGracefully().toCompletableFuture()
                    runningTaskWasCounted = !completionDuringDispatch.done && taskTracker.reportActiveTasks().getAsLong() == 1L
                } as LongConsumer,
                { Runnable command -> command.run() } as Executor, taskTracker)
        def event = Mock(DatabaseChangeEvent)
        event.eventType >> DatabaseChangeEvent.EventType.SHUTDOWN
        event.regId >> 41L

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        runningTaskWasCounted
        completionDuringDispatch != null
        completionDuringDispatch.done
    }

    void "waits for one running callback and discards the next during graceful shutdown"() {
        given:
        def taskTracker = new OracleChangeNotificationTaskTracker()
        def callbacksStarted = new CountDownLatch(1)
        def releaseCallbacks = new CountDownLatch(1)
        def executor = new ChangeNotificationQueue('oracle-serial-shutdown', 2)
        def shutdownRequests = new AtomicInteger()
        def method = Stub(ExecutableMethod) {
            invoke(_, _) >> {
                shutdownRequests.incrementAndGet()
                callbacksStarted.countDown()
                assert releaseCallbacks.await(5, TimeUnit.SECONDS)
                null
            }
        }
        def dispatcher = dispatcher(definition(null, method, new Properties()), Mock(BeanContext), Mock(LongConsumer),
                Mock(BiConsumer), Mock(LongConsumer), Mock(LongConsumer), executor, taskTracker)
        def firstEvent = Mock(DatabaseChangeEvent)
        firstEvent.eventType >> DatabaseChangeEvent.EventType.OBJCHANGE
        firstEvent.regId >> 41L
        def secondEvent = Mock(DatabaseChangeEvent)
        secondEvent.eventType >> DatabaseChangeEvent.EventType.OBJCHANGE
        secondEvent.regId >> 42L

        when:
        dispatcher.onDatabaseChangeNotification(firstEvent)
        boolean firstCallbackStarted = callbacksStarted.await(5, TimeUnit.SECONDS)
        dispatcher.onDatabaseChangeNotification(secondEvent)
        def shutdown = taskTracker.shutdownGracefully().toCompletableFuture()
        long outstandingCallbacks = taskTracker.reportActiveTasks().orElseThrow()
        releaseCallbacks.countDown()
        dispatcher.close()
        assert executor.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
        shutdown.get(5, TimeUnit.SECONDS)

        then:
        firstCallbackStarted
        outstandingCallbacks == 1L
        shutdownRequests.get() == 1
        executor.stopped
        taskTracker.reportActiveTasks().orElseThrow() == 0L

        cleanup:
        releaseCallbacks.countDown()
        dispatcher.close()
        executor.stop().toCompletableFuture().get(5, TimeUnit.SECONDS) == null
    }

    void "dispatches a full-table notification as one invalidation without row details"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def definition = definition(beanDefinition, method, new Properties())
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.ALL_ROWS)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def dispatcher = dispatcher(definition, beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * table.getRowChangeDescription()
    }

    void "dispatches a #operation notification as one invalidation without row details"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(operation)
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * table.getRowChangeDescription()

        where:
        operation << [TableChangeDescription.TableOperation.ALTER, TableChangeDescription.TableOperation.DROP]
    }

    void "dispatches one invalidation when a matching table has no row descriptions"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.UPDATE)
        table.getRowChangeDescription() >> rows
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })

        where:
        rows << [null, [] as RowChangeDescription[]]
    }

    void "suppresses valid row changes when another row has no ROWID"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def rowId = Mock(ROWID)
        def validRow = Mock(RowChangeDescription)
        validRow.getRowid() >> rowId
        validRow.getRowOperations() >> EnumSet.of(RowChangeDescription.RowOperation.INSERT)
        def rowWithoutId = Mock(RowChangeDescription)
        rowWithoutId.getRowid() >> null
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.INSERT)
        table.getRowChangeDescription() >> ([validRow, rowWithoutId] as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * rowId.stringValue()
    }

    void "dispatches one invalidation when a row has no operation"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def row = Mock(RowChangeDescription)
        row.getRowid() >> Mock(ROWID)
        row.getRowOperations() >> EnumSet.noneOf(RowChangeDescription.RowOperation)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK"
        table.getTableOperations() >> EnumSet.of(TableChangeDescription.TableOperation.UPDATE)
        table.getRowChangeDescription() >> ([row] as RowChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def dispatcher = dispatcher(definition(beanDefinition, method, new Properties()), beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
    }

    void "dispatches one invalidation for a dependent query table"() {
        given:
        def beanDefinition = Mock(BeanDefinition)
        def bean = new Object()
        def beanContext = Mock(BeanContext)
        beanContext.getBean(beanDefinition) >> bean
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        def properties = new Properties()
        properties.setProperty(OracleConnection.DCN_QUERY_CHANGE_NOTIFICATION, "true")
        def definition = definition(beanDefinition, method, properties)
        def table = Mock(TableChangeDescription)
        table.getTableName() >> "BOOK_CATEGORY"
        def query = Mock(QueryChangeDescription)
        query.getTableChangeDescription() >> ([table] as TableChangeDescription[])
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.QUERYCHANGE
        event.getTableChangeDescription() >> null
        event.getQueryChangeDescription() >> ([query] as QueryChangeDescription[])
        def dispatcher = dispatcher(definition, beanContext)

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        1 * method.invoke(bean, { Object[] arguments -> isInvalidation(arguments) })
        0 * table.getRowChangeDescription()
    }

    void "handles unexpected asynchronous dispatch exceptions"() {
        given:
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> { throw new IllegalStateException("Unexpected dispatch failure") }
        def dispatcher = dispatcher()

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        noExceptionThrown()
    }

    void "allows JVM errors from asynchronous dispatch to propagate"() {
        given:
        def event = Mock(DatabaseChangeEvent)
        event.getEventType() >> DatabaseChangeEvent.EventType.OBJCHANGE
        event.getTableChangeDescription() >> { throw new AssertionError("Fatal dispatch failure") }
        def dispatcher = dispatcher()

        when:
        dispatcher.onDatabaseChangeNotification(event)

        then:
        def error = thrown(AssertionError)
        error.message == "Fatal dispatch failure"
    }

    private OracleChangeNotificationDispatcher dispatcher() {
        return dispatcher(definition(), Mock(BeanContext))
    }

    private OracleChangeListenerDefinition definition() {
        def method = Mock(ExecutableMethod)
        method.getDescription(true) >> "void onChange(ChangeEvent<Book>)"
        return definition(null, method, new Properties())
    }

    private static OracleChangeListenerDefinition definition(BeanDefinition beanDefinition,
                                                             ExecutableMethod method,
                                                             Properties properties) {
        return new OracleChangeListenerDefinition(beanDefinition, method, OracleTableIdentifier.parse("BOOK"),
                "SELECT * FROM BOOK", null, properties)
    }

    private OracleChangeNotificationDispatcher dispatcher(OracleChangeListenerDefinition definition,
                                                          BeanContext beanContext) {
        return dispatcher(definition, beanContext, Stub(ChangeListenerExceptionHandler))
    }

    private OracleChangeNotificationDispatcher dispatcher(OracleChangeListenerDefinition definition,
                                                          BeanContext beanContext,
                                                          ChangeListenerExceptionHandler exceptionHandler) {
        LongConsumer registrationPurgedHandler = { long ignored -> } as LongConsumer
        BiConsumer<Long, DatabaseChangeEvent.AdditionalEventType> deregistrationHandler =
                { Long ignored, DatabaseChangeEvent.AdditionalEventType ignoredType -> } as BiConsumer
        LongConsumer queryDeregistrationHandler = { long ignored -> } as LongConsumer
        return dispatcher(definition, beanContext,
                registrationPurgedHandler, deregistrationHandler, queryDeregistrationHandler,
                { long ignored -> } as LongConsumer, { Runnable task -> task.run() } as Executor,
                new OracleChangeNotificationTaskTracker(), exceptionHandler)
    }

    private OracleChangeNotificationDispatcher dispatcher(OracleChangeListenerDefinition definition,
                                                          BeanContext beanContext,
                                                          LongConsumer registrationPurgedHandler,
                                                          BiConsumer<Long, DatabaseChangeEvent.AdditionalEventType> deregistrationHandler,
                                                          LongConsumer queryDeregistrationHandler) {
        Executor executor = { Runnable command -> command.run() } as Executor
        return dispatcher(definition, beanContext, registrationPurgedHandler,
                deregistrationHandler, queryDeregistrationHandler,
                { long ignored -> } as LongConsumer,
                executor, new OracleChangeNotificationTaskTracker())
    }

    private OracleChangeNotificationDispatcher dispatcher(OracleChangeListenerDefinition definition,
                                                          BeanContext beanContext,
                                                          LongConsumer registrationPurgedHandler,
                                                          BiConsumer<Long, DatabaseChangeEvent.AdditionalEventType> deregistrationHandler,
                                                          LongConsumer queryDeregistrationHandler,
                                                          Object executor,
                                                          OracleChangeNotificationTaskTracker taskTracker) {
        return dispatcher(definition, beanContext, registrationPurgedHandler,
                deregistrationHandler, queryDeregistrationHandler,
                { long ignored -> } as LongConsumer, executor, taskTracker)
    }

    private OracleChangeNotificationDispatcher dispatcher(OracleChangeListenerDefinition definition,
                                                          BeanContext beanContext,
                                                          LongConsumer registrationPurgedHandler,
                                                          BiConsumer<Long, DatabaseChangeEvent.AdditionalEventType> deregistrationHandler,
                                                          LongConsumer queryDeregistrationHandler,
                                                          LongConsumer databaseShutdownHandler,
                                                          Object executor,
                                                          OracleChangeNotificationTaskTracker taskTracker,
                                                          ChangeListenerExceptionHandler exceptionHandler = null) {
        def subscription = Stub(mockMaker: MockMakers.mockito, OracleChangeNotificationSubscription) {
            handleRegistrationPurged(_) >> { long id -> registrationPurgedHandler.accept(id) }
            handleRegistrationDeregistered(_, _) >> { long id, DatabaseChangeEvent.AdditionalEventType reason ->
                deregistrationHandler.accept(id, reason)
            }
            handleQueryDeregistered(_) >> { long id -> queryDeregistrationHandler.accept(id) }
            handleRegistrationUnavailable(_, null) >> { long id, Throwable ignored -> databaseShutdownHandler.accept(id) }
            acceptsDataNotification(_) >> true
            enqueueDataNotification(_, _) >> { long id, Runnable enqueue -> enqueue.run() }
        }
        beanContext.createExecutionHandle(definition.beanDefinition(), definition.method()) >> {
            def beanDefinition = definition.beanDefinition()
            ExecutionHandle.of(beanDefinition == null ? null : beanContext.getBean(beanDefinition), definition.method())
        }
        def handler = exceptionHandler ?: Stub(ChangeListenerExceptionHandler)
        def dispatcher = new OracleChangeNotificationDispatcher(
                "inventory", definition, beanContext, notificationQueue(executor), taskTracker, subscription, handler)
        dispatcher.configureRegistrationOptions(definition.registrationProperties())
        return dispatcher
    }

    private ChangeNotificationQueue notificationQueue(Object executor) {
        if (executor instanceof ChangeNotificationQueue) {
            return (ChangeNotificationQueue) executor
        }
        def stopped = new AtomicBoolean()
        Stub(ChangeNotificationQueue) {
            enqueue(_ as Runnable, _ as Runnable) >> { Runnable task, Runnable refresh -> executor.execute(task) }
            enqueueInvalidation(_ as Runnable) >> { Runnable task -> executor.execute(task) }
            enqueueFinal(_ as Runnable) >> { Runnable task -> executor.execute(task) }
            stop() >> { stopped.set(true); CompletableFuture.completedStage(null) }
            isStopped() >> { stopped.get() }
        }
    }

    private List<Map> recordStatements(JdbcRepositoryOperations operations, Map<String, ?> database) {
        openConnections(operations)
        def statements = []
        operations.findStream(_ as PreparedQuery) >> { PreparedQuery query ->
            def bound = []
            query.bindParameters([bindOne: { binding, value -> bound << value }] as BindableParametersStoredQuery.Binder)
            assert query.hasResultConsumer()
            assert joinedOperationsScope
            SqlResultConsumer consumer = query.getParameterInRole(SqlResultConsumer.ROLE, SqlResultConsumer).orElseThrow()
            def found = bound.findAll { database.containsKey(it) }
            statements << [sql: query.query, boundRowIds: bound]
            found.each { String rowId ->
                def resultSet = [getString: { int column -> column == 1 ? rowId : null }] as ResultSet
                consumer.accept(database[rowId], [getResultSet: { -> resultSet }] as ResultConsumer.Context)
            }
            found.collect { database[it] }.stream()
        }
        statements
    }

    private void openConnections(JdbcRepositoryOperations operations) {
        connectionOperations.execute(_ as ConnectionDefinition, _ as Function) >> { ConnectionDefinition definition, Function callback ->
            connectionDefinitions << definition
            callback.apply(null)
        }
        // The batch joins the scope through the repository operations, which apply the tenant schema.
        operations.execute(_ as ConnectionCallback) >> { ConnectionCallback callback ->
            joinedOperationsScope = true
            try {
                return callback.call(null)
            } finally {
                joinedOperationsScope = false
            }
        }
    }

    private OracleReloadConnection reloadConnection() {
        return new OracleReloadConnection(connectionOperations, ConnectionDefinition.READ_ONLY, true)
    }

    private static boolean isInvalidation(Object[] arguments) {
        ChangeEvent<?> changeEvent = arguments[0] as ChangeEvent<?>
        return changeEvent.operation() == ChangeOperation.INVALIDATE &&
                changeEvent.entity().isEmpty() &&
                changeEvent.metadata(OracleChangeEventMetadata).isEmpty()
    }

    private static ChangeEvent<?> eventArgument(Object value) {
        if (value instanceof ChangeEvent) {
            return value as ChangeEvent<?>
        }
        if (value instanceof Object[]) {
            for (int i = ((Object[]) value).length - 1; i >= 0; i--) {
                ChangeEvent<?> event = eventArgument(((Object[]) value)[i])
                if (event != null) {
                    return event
                }
            }
        } else if (value instanceof Collection) {
            List values = new ArrayList((Collection) value)
            for (int i = values.size() - 1; i >= 0; i--) {
                ChangeEvent<?> event = eventArgument(values[i])
                if (event != null) {
                    return event
                }
            }
        }
        return null
    }
}
