package io.micronaut.data.jdbc.h2.schemafailure

import io.micronaut.context.ApplicationContext
import spock.lang.Specification

import java.sql.SQLException

/**
 * A batch create that fails falls back to creating the tables one by one, and startup still fails when a table
 * cannot be created.
 */
class BatchSchemaGenerationFailureSpec extends Specification {

    void "a table that cannot be created fails startup with batch generation"() {
        when:
        start(true).close()

        then:
        def e = thrown(Exception)
        def cause = sqlCause(e)
        cause != null
        cause.suppressed.length > 0
    }

    void "without batch generation a table that cannot be created is only logged, as before"() {
        when:
        start(false).close()

        then:
        noExceptionThrown()
    }

    private static ApplicationContext start(boolean batch) {
        return ApplicationContext.run([
                'datasources.default.url'            : "jdbc:h2:mem:batchfailure${batch};DB_CLOSE_DELAY=10".toString(),
                'datasources.default.driverClassName': 'org.h2.Driver',
                'datasources.default.username'       : '',
                'datasources.default.password'       : '',
                'datasources.default.dialect'        : 'H2',
                'datasources.default.schema-generate': 'CREATE',
                'datasources.default.batch-generate' : batch,
                'datasources.default.packages'       : 'io.micronaut.data.jdbc.h2.schemafailure',
        ])
    }

    private static SQLException sqlCause(Throwable e) {
        Throwable cause = e
        while (cause != null && !(cause instanceof SQLException)) {
            cause = cause.cause
        }
        return (SQLException) cause
    }
}
