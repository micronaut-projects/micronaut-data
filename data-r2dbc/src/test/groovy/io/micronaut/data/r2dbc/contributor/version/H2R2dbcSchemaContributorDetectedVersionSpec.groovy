package io.micronaut.data.r2dbc.contributor.version

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.r2dbc.config.R2dbcSchemaContributor
import io.micronaut.data.runtime.config.SqlDialectOptionsConfiguration
import io.micronaut.data.runtime.schema.SchemaContext
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Singleton
import reactor.core.publisher.Mono
import spock.lang.Specification

/**
 * R2DBC schema contributors see the database version that schema generation detected, not only a configured one.
 */
class H2R2dbcSchemaContributorDetectedVersionSpec extends Specification {

    void "a contributor sees the detected database version"() {
        given:
        ApplicationContext context = start(true)
        String detected = Mono.usingWhen(context.getBean(ConnectionFactory).create(),
            { Connection connection -> Mono.just(SqlDialectOptionsConfiguration.parseMajorMinor(connection.metadata.databaseVersion)) },
            { Connection connection -> connection.close() }).block()

        expect:
        detected != null
        context.getBean(VersionContributor).contexts.last().dialectVersion() == detected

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

    private static ApplicationContext start(boolean detectVersion) {
        String prefix = 'r2dbc.datasources.default'
        return ApplicationContext.run([
            'spec.name'                               : 'H2R2dbcSchemaContributorDetectedVersionSpec',
            (prefix + '.url')                         : "r2dbc:h2:mem:///contributorVersion${System.nanoTime()};DB_CLOSE_DELAY=10".toString(),
            (prefix + '.schema-generate')             : 'CREATE_DROP',
            (prefix + '.dialect')                     : 'h2',
            (prefix + '.username')                    : '',
            (prefix + '.password')                    : '',
            (prefix + '.packages')                    : 'io.micronaut.data.r2dbc.contributor.version',
            (prefix + '.dialect-options.detect-version'): String.valueOf(detectVersion)
        ])
    }

    @Singleton
    @Requires(property = 'spec.name', value = 'H2R2dbcSchemaContributorDetectedVersionSpec')
    static class VersionContributor implements R2dbcSchemaContributor {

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
