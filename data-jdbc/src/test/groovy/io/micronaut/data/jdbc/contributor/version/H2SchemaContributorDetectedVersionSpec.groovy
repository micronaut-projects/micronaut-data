package io.micronaut.data.jdbc.contributor.version

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.env.PropertyPlaceholderResolver
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.config.JdbcSchemaContributor
import io.micronaut.data.jdbc.config.SchemaGenerator
import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.runtime.schema.SchemaContext
import jakarta.inject.Singleton
import spock.lang.Specification

import javax.sql.DataSource
import java.sql.Connection
import java.sql.Statement

/**
 * Schema contributors see the database version that schema generation detected, not only a configured one.
 */
class H2SchemaContributorDetectedVersionSpec extends Specification {

    void "a contributor sees the detected database version"() {
        given:
        ApplicationContext context = start(true)
        String detected = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource)).connection.withCloseable { Connection connection ->
            connection.metaData.databaseMajorVersion + "." + connection.metaData.databaseMinorVersion
        }

        expect: "the statements are built for the detected version, and the tables are left to the generator"
        context.getBean(VersionContributor).contexts.last().dialectVersion() == detected
        context.getBean(VersionContributor).contexts.last().entities()*.name == [VersionedNote.name]

        cleanup:
        context.close()
    }

    void "without detection a contributor sees no version"() {
        given:
        ApplicationContext context = start(false)

        expect:
        context.getBean(VersionContributor).contexts*.dialectVersion() == [null]

        cleanup:
        context.close()
    }

    void "contributed statements are executed without being prepared"() {
        given:
        Connection connection = Mock(Connection)
        Statement statement = Mock(Statement)
        PropertyPlaceholderResolver resolver = Mock(PropertyPlaceholderResolver) {
            getPrefix() >> '${'
        }

        when:
        SchemaGenerator.executeContributed(connection, resolver, ["CREATE VIEW v AS SELECT '?' AS q"], 'CREATE')

        then:
        1 * connection.createStatement() >> statement
        1 * statement.execute("CREATE VIEW v AS SELECT '?' AS q")
        0 * connection.prepareStatement(_)
    }

    private static ApplicationContext start(boolean detectVersion) {
        return ApplicationContext.run([
            'spec.name'                                      : 'H2SchemaContributorDetectedVersionSpec',
            'datasources.default.url'                        : "jdbc:h2:mem:contributorVersion${System.nanoTime()};DB_CLOSE_DELAY=-1",
            'datasources.default.driver-class-name'          : 'org.h2.Driver',
            'datasources.default.username'                   : 'sa',
            'datasources.default.password'                   : '',
            'datasources.default.dialect'                    : 'H2',
            'datasources.default.schema-generate'            : 'CREATE_DROP',
            'datasources.default.dialect-options.detect-version': String.valueOf(detectVersion),
            'datasources.default.packages'                   : 'io.micronaut.data.jdbc.contributor.version'
        ])
    }

    @Singleton
    @Requires(property = 'spec.name', value = 'H2SchemaContributorDetectedVersionSpec')
    static class VersionContributor implements JdbcSchemaContributor {

        List<SchemaContext> contexts = []

        @Override
        List<String> buildCreateStatements(SchemaContext context, List<PersistentEntity> entities) {
            contexts << context
            return ["CREATE VIEW IF NOT EXISTS versioned_note_texts AS SELECT text FROM versioned_note"]
        }
    }
}

@MappedEntity("versioned_note")
class VersionedNote {
    @Id
    @GeneratedValue
    Long id

    String text
}
