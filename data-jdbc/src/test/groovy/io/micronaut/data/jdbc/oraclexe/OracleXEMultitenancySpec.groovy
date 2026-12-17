package io.micronaut.data.jdbc.oraclexe

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micronaut.context.ApplicationContext
import io.micronaut.context.env.Environment
import io.micronaut.data.jdbc.AbstractJdbcMultitenancySpec
import io.micronaut.data.jdbc.CleanupTestResourcesDatabaseTestPropertyProvider
import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.core.type.Argument
import io.micronaut.data.connection.ConnectionOperations
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.config.DataJdbcConfiguration
import io.micronaut.data.jdbc.notification.oracle.OracleChangeListenerEntityLoader
import io.micronaut.data.jdbc.notification.oracle.OracleReloadConnection
import io.micronaut.data.jdbc.operations.DefaultJdbcRepositoryOperations
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.runtime.config.DataSettings
import io.micronaut.data.runtime.criteria.RuntimeCriteriaBuilder
import io.micronaut.data.tck.entities.Book
import io.micronaut.test.extensions.junit5.annotation.TestResourcesScope
import io.micronaut.test.support.TestPropertyProviderFactory
import org.slf4j.LoggerFactory
import spock.lang.Shared

import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Statement
import javax.sql.DataSource

@TestResourcesScope("multitenancy-oracle")
class OracleXEMultitenancySpec extends AbstractJdbcMultitenancySpec implements CleanupTestResourcesDatabaseTestPropertyProvider {

    @Shared
    boolean schemaPrivilegesGranted

    def setup() {
        if (!schemaPrivilegesGranted) {
            grantSchemaPrivileges()
            schemaPrivilegesGranted = true
        }
    }

    @Override
    Map<String, String> getExtraProperties() {
        return [bookRepositoryClass: OracleXEBookRepository.name]
    }

    @Override
    Map<String, String> getDataSourceProperties() {
        return [
                'db-type'        : 'oracle',
                'schema-generate': 'CREATE_DROP',
                'dialect'        : 'ORACLE',
                'packages'       : 'io.micronaut.data.tck.entities'
        ]
    }

    void "schema generation restores the session schema of the pooled connection"() {
        given:
        ApplicationContext context = ApplicationContext.run(testResourcesProperties() + getDataSourceProperties('default') + [
                'datasources.default.schema-generate'     : 'CREATE',
                'datasources.default.schema-generate-name': 'gen_restore',
                'datasources.default.max-active'          : '1',
                'datasources.default.initial-size'        : '1'
        ], Environment.TEST)
        DataSource dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))

        when:
        String currentSchema = null
        String sessionUser = null
        try (Connection connection = dataSource.connection;
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'), SYS_CONTEXT('USERENV', 'SESSION_USER') FROM DUAL")) {
            resultSet.next()
            currentSchema = resultSet.getString(1)
            sessionUser = resultSet.getString(2)
        }

        then:
        sessionUser
        currentSchema == sessionUser

        cleanup:
        context?.close()
    }

    void "batched change listener reload reads every row from the tenant schema in one query"() {
        given:
        ApplicationContext context = ApplicationContext.run(testResourcesProperties() + getDataSourceProperties('default') + [
                'micronaut.data.multi-tenancy.mode'                    : 'SCHEMA',
                'micronaut.multitenancy.tenantresolver.fixed.enabled'  : 'true',
                'micronaut.multitenancy.tenantresolver.fixed.tenant-id': 'RELOAD_TENANT',
                'datasources.default.schema-generate'                  : 'CREATE_DROP',
                'datasources.default.schema-generate-names[0]'         : 'RELOAD_TENANT'
        ], Environment.TEST)
        def operations = context.getBean(DefaultJdbcRepositoryOperations)
        def repository = context.getBean(OracleXEBookRepository)
        def first = repository.save(new Book(title: 'Tenant first', totalPages: 1))
        def second = repository.save(new Book(title: 'Tenant second', totalPages: 2))
        // Runs through the repository operations, so it reads the tenant schema.
        Map<Long, String> rowIdsById = operations.execute { connection ->
            connection.createStatement().withCloseable { statement ->
                statement.executeQuery('SELECT id, ROWIDTOCHAR(ROWID) FROM book').withCloseable { rows ->
                    Map<Long, String> ids = [:]
                    while (rows.next()) {
                        ids[rows.getLong(1)] = rows.getString(2)
                    }
                    ids
                }
            }
        }
        def loader = new OracleChangeListenerEntityLoader<>(operations,
                OracleReloadConnection.of(context.getBean(Argument.of(ConnectionOperations, Connection)),
                        context.getBean(DataJdbcConfiguration)),
                Book, rowIdReloadQuery(operations))
        def batch = loader.newBatch([rowIdsById[first.id], rowIdsById[second.id]])
        def queryLogger = (Logger) LoggerFactory.getLogger(DataSettings.QUERY_LOG.name)
        def previousLevel = queryLogger.level
        def queryLog = new ListAppender<ILoggingEvent>()
        queryLog.start()
        queryLogger.addAppender(queryLog)
        queryLogger.level = Level.DEBUG

        when:
        def reloadedFirst = batch.reload(rowIdsById[first.id])
        def reloadedSecond = batch.reload(rowIdsById[second.id])
        def queries = queryLog.list*.formattedMessage.findAll { it.startsWith('Executing Query') && it.contains('ROWID') }

        then:
        reloadedFirst.title == 'Tenant first'
        reloadedSecond.title == 'Tenant second'
        queries.count { it.contains('ROWID IN (') } == 1
        queries.count { it.contains('ROWID = ?') } == 0

        cleanup:
        queryLogger?.detachAppender(queryLog)
        queryLogger?.level = previousLevel
        context?.close()
    }

    /**
     * Builds the same mapped ROWID reload query that the annotation processor generates for a listener.
     */
    private static String rowIdReloadQuery(DefaultJdbcRepositoryOperations operations) {
        def criteriaBuilder = new RuntimeCriteriaBuilder()
        def query = criteriaBuilder.createQuery()
        query.select(query.from(operations.getEntity(Book)))
        query.where(criteriaBuilder.equal(
                criteriaBuilder.function('ROWID', String), criteriaBuilder.parameter(String, 'rowId')))
        return query.build(AnnotationMetadata.EMPTY_METADATA, new SqlQueryBuilder(Dialect.ORACLE)).query
    }

    /**
     * Schema multitenancy on Oracle creates users and tables in other schemas, so the application
     * user needs system privileges. Test Resources starts Oracle Free with the same password for
     * SYSTEM and the application user, which lets the spec grant them.
     */
    private void grantSchemaPrivileges() {
        ApplicationContext context = ApplicationContext.run(testResourcesProperties() + getDataSourceProperties('default') + [
                'datasources.default.schema-generate': 'NONE'
        ], Environment.TEST)
        try {
            String url = context.getRequiredProperty('datasources.default.url', String)
            String username = context.getRequiredProperty('datasources.default.username', String)
            String password = context.getRequiredProperty('datasources.default.password', String)
            try (Connection connection = DriverManager.getConnection(url, 'system', password);
                 Statement statement = connection.createStatement()) {
                statement.execute("""GRANT CREATE USER, CREATE ANY TABLE, ALTER ANY TABLE, DROP ANY TABLE, CREATE ANY INDEX,
                    CREATE ANY SEQUENCE, DROP ANY SEQUENCE, SELECT ANY SEQUENCE, SELECT ANY TABLE, INSERT ANY TABLE,
                    UPDATE ANY TABLE, DELETE ANY TABLE, LOCK ANY TABLE TO $username""".toString())
            }
        } finally {
            context.close()
        }
    }

    private Map<String, String> testResourcesProperties() {
        Map<String, String> properties = new HashMap<>(extraProperties)
        ServiceLoader.load(TestPropertyProviderFactory).stream()
                .forEach { properties.putAll(it.get().create([:], this.class).get()) }
        return properties
    }
}
