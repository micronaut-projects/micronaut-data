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
package io.micronaut.data.placeholders.jdbc.embeddedid

import io.micronaut.context.ApplicationContext
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlDialectOptions
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationResult
import io.micronaut.data.model.query.builder.sql.validation.SqlTableMappingValidator
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.data.model.schema.sql.metadata.SqlColumnMetadata
import io.micronaut.data.model.schema.sql.metadata.SqlIndexMetadata
import io.micronaut.data.model.schema.sql.metadata.SqlTableMetadata
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import jakarta.persistence.Id
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import javax.sql.DataSource
import java.sql.SQLException
import java.sql.Types

/**
 * A {@code @Column(unique = true)} component of an {@code @EmbeddedId} is a unique constraint of its own column.
 */
class H2EmbeddedIdUniqueComponentSpec extends Specification {

    static final Map<String, String> PROPERTIES = [
            'datasources.default.url'            : 'jdbc:h2:mem:embeddedIdUnique;LOCK_TIMEOUT=10000;DB_CLOSE_ON_EXIT=FALSE;DB_CLOSE_DELAY=-1',
            'datasources.default.schema-generate': 'CREATE_DROP',
            'datasources.default.dialect'        : 'H2',
            'datasources.default.username'       : '',
            'datasources.default.password'       : '',
            'datasources.default.packages'       : H2EmbeddedIdUniqueComponentSpec.package.name,
            'datasources.default.driverClassName': 'org.h2.Driver',
            'datasources.default.schema-generate-unique-constraints': 'true'
    ]

    @Shared
    @AutoCleanup
    ApplicationContext context = ApplicationContext.run(PROPERTIES)

    void 'the unique component of a composite key is created as a unique index and validated'() {
        given:
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))

        when:
        def uniqueIndexes = uniqueIndexColumns(dataSource, 'embedded_id_unique_item')

        then:"The primary key covers both columns, only the unique component has an index of its own"
        uniqueIndexes.values().toSet() == [['carrier', 'tracking_no'], ['tracking_no']].toSet()

        when:"The created schema is validated"
        ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        noExceptionThrown()
    }

    void 'the unique component of a single column key is only indexed by the primary key'() {
        given:
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def entity = context.getBean(RuntimeEntityRegistry).getEntity(SingleEmbeddedIdUniqueItem)

        when:
        def uniqueIndexes = uniqueIndexColumns(dataSource, 'single_embedded_id_unique_item')

        then:"No unique constraint duplicates the primary key"
        SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first().uniqueConstraints().isEmpty()
        uniqueIndexes.values().toList() == [['tracking_no']]
    }

    void 'a unique column with a named unique constraint on it is created and validated once'() {
        given:
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.H2 }
        def entity = context.getBean(RuntimeEntityRegistry).getEntity(NamedEmailUniqueItem)
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first()

        when:
        def uniqueIndexes = uniqueIndexColumns(dataSource, 'named_email_unique_item')
        def metadata = new SqlTableMetadata(null, null, 'named_email_unique_item')
        metadata.setIndexes([new SqlIndexMetadata('uk_named_email', true, ['EMAIL'])])
        def result = new SchemaValidationResult()
        validator.validateUniqueConstraints(mapping, metadata, result)

        then:"Only the named unique index is created and expected"
        uniqueIndexes.findAll { it.value == ['email'] }.keySet() == ['uk_named_email'] as Set
        mapping.uniqueConstraints()*.name() == ['uk_named_email']
        !result.hasErrors()
        result.warnings.isEmpty()
    }

    void 'a unique column covered by a declared unique index is created and validated once'() {
        given:
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def entity = context.getBean(RuntimeEntityRegistry).getEntity(IndexedEmailUniqueItem)

        when:
        def uniqueIndexes = uniqueIndexColumns(dataSource, 'indexed_email_unique_item')

        then:"Only the declared unique index is created, the validation expects no other"
        uniqueIndexes.findAll { it.value == ['email'] }.keySet() == ['idx_indexed_email'] as Set
        SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first().uniqueConstraints().isEmpty()
    }

    void 'a declared index on the column of a unique constraint is created unique, enforced and validated'() {
        given:
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.H2 }
        def entity = context.getBean(RuntimeEntityRegistry).getEntity(PlainIndexedEmailItem)
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first()

        expect:"The declared index is the only index on email, created unique"
        uniqueIndexColumns(dataSource, 'plain_indexed_email_item').findAll { it.value == ['email'] }.keySet() == ['idx_plain_indexed_email'] as Set
        SqlSchemaUtils.withUniqueConstraintIndexes(mapping).uniqueConstraints().isEmpty()

        when:"A duplicate email is inserted"
        dataSource.connection.withCloseable { connection ->
            connection.createStatement().withCloseable { statement ->
                statement.executeUpdate("INSERT INTO plain_indexed_email_item (id, email) VALUES (1, 'a@b.c')")
                statement.executeUpdate("INSERT INTO plain_indexed_email_item (id, email) VALUES (2, 'a@b.c')")
            }
        }

        then:
        thrown(SQLException)

        when:"The table has a non unique index of the same name on email"
        def metadata = new SqlTableMetadata(null, null, 'plain_indexed_email_item')
        metadata.addColumn(new SqlColumnMetadata('id', Types.BIGINT, 'BIGINT', 64, 0, false))
        metadata.addColumn(new SqlColumnMetadata('email', Types.VARCHAR, 'CHARACTER VARYING', 255, 0, false))
        metadata.setPrimaryKeyColumns(['id'])
        metadata.setIndexes([new SqlIndexMetadata('idx_plain_indexed_email', false, ['email'])])
        def result = new SchemaValidationResult()
        validator.validateTable(mapping, metadata, SqlDialectOptions.defaults(Dialect.H2), result)
        validator.validateUniqueConstraints(mapping, metadata, result)

        then:"The declared index is found, the unique constraint on email is not"
        !result.hasErrors()
        result.warnings.size() == 1
        result.warnings.first() ==~ /Unique constraint \[\w+\] on columns \[email\] not found in table \[plain_indexed_email_item\]/
    }

    void 'a declared index and a unique constraint on the same columns are validated apart'() {
        given:"A plain index on (a, b), the declared one, and a unique index on (b, a), enforcing the unique constraint"
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.H2 }
        def entity = context.getBean(RuntimeEntityRegistry).getEntity(PlainIndexedPairItem)
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first()
        def metadata = new SqlTableMetadata(null, null, 'plain_indexed_pair_item')
        metadata.addColumn(new SqlColumnMetadata('id', Types.BIGINT, 'BIGINT', 64, 0, false))
        metadata.addColumn(new SqlColumnMetadata('a', Types.VARCHAR, 'CHARACTER VARYING', 255, 0, false))
        metadata.addColumn(new SqlColumnMetadata('b', Types.VARCHAR, 'CHARACTER VARYING', 255, 0, false))
        metadata.setPrimaryKeyColumns(['id'])
        metadata.setIndexes([
                new SqlIndexMetadata('idx_plain_indexed_pair', false, ['a', 'b']),
                new SqlIndexMetadata('uk_other_order', true, ['b', 'a'])
        ])
        def result = new SchemaValidationResult()

        when:
        validator.validateTable(mapping, metadata, SqlDialectOptions.defaults(Dialect.H2), result)
        validator.validateUniqueConstraints(mapping, metadata, result)

        then:"Each declaration is satisfied by its own index"
        !result.hasErrors()
        result.warnings.isEmpty()

        and:"The creation merges them into the declared index, created unique"
        def created = SqlSchemaUtils.withUniqueConstraintIndexes(mapping)
        created.uniqueConstraints().isEmpty()
        created.indexes().collect { [it.name(), it.unique()] } == [['idx_plain_indexed_pair', true]]
    }

    void 'a missing unique index of the unique component is reported'() {
        given:"The table has only the primary key index"
        def validator = context.getBeansOfType(SqlTableMappingValidator).find { it.supportedDialect == Dialect.H2 }
        def entity = context.getBean(RuntimeEntityRegistry).getEntity(EmbeddedIdUniqueItem)
        def mapping = SqlSchemaUtils.getSqlTableMappings(entity, Dialect.H2).first()
        def metadata = new SqlTableMetadata(null, null, 'embedded_id_unique_item')
        metadata.setIndexes([new SqlIndexMetadata('pk_embedded_id_unique_item', true, ['CARRIER', 'TRACKING_NO'])])
        def result = new SchemaValidationResult()

        when:
        validator.validateUniqueConstraints(mapping, metadata, result)

        then:"The composite primary key doesn't make the component unique"
        !result.hasErrors()
        result.warnings.size() == 1
        result.warnings.first() ==~ /Unique constraint \[\w+\] on columns \[tracking_no\] not found in table \[embedded_id_unique_item\]/
    }

    private static Map<String, List<String>> uniqueIndexColumns(DataSource dataSource, String table) {
        Map<String, Map<Integer, String>> indexes = [:]
        dataSource.connection.withCloseable { connection ->
            // The table name can be stored as declared (escaped) or in upper case
            [table, table.toUpperCase(Locale.ENGLISH)].each { tableName ->
                connection.metaData.getIndexInfo(null, null, tableName, true, true).withCloseable { rs ->
                    while (rs.next()) {
                        indexes.computeIfAbsent(rs.getString('INDEX_NAME').toLowerCase(Locale.ENGLISH), k -> new TreeMap<>())
                            .put(rs.getInt('ORDINAL_POSITION'), rs.getString('COLUMN_NAME').toLowerCase(Locale.ENGLISH))
                    }
                }
            }
        }
        return indexes.collectEntries { name, columns -> [name, columns.values().toList()] }
    }
}

@Embeddable
class EmbeddedIdUniqueKey {
    Long carrier
    @Column(name = "tracking_no", unique = true)
    String trackingNo
}

@Entity
@Table(name = "embedded_id_unique_item")
class EmbeddedIdUniqueItem {
    @EmbeddedId
    EmbeddedIdUniqueKey id
    String label
}

@Embeddable
class SingleEmbeddedIdUniqueKey {
    @Column(name = "tracking_no", unique = true)
    String trackingNo
}

@Entity
@Table(name = "single_embedded_id_unique_item")
class SingleEmbeddedIdUniqueItem {
    @EmbeddedId
    SingleEmbeddedIdUniqueKey id
    String label
}

@Entity
@Table(name = "named_email_unique_item", uniqueConstraints = @UniqueConstraint(name = "uk_named_email", columnNames = "email"))
class NamedEmailUniqueItem {
    @Id
    Long id
    @Column(unique = true)
    String email
}

@Entity
@Table(name = "indexed_email_unique_item", indexes = @jakarta.persistence.Index(name = "idx_indexed_email", columnList = "email", unique = true))
class IndexedEmailUniqueItem {
    @Id
    Long id
    @Column(unique = true)
    String email
}

@Entity
@Table(name = "plain_indexed_email_item", indexes = @jakarta.persistence.Index(name = "idx_plain_indexed_email", columnList = "email"))
class PlainIndexedEmailItem {
    @Id
    Long id
    @Column(unique = true)
    String email
}

@Entity
@Table(name = "plain_indexed_pair_item", indexes = @jakarta.persistence.Index(name = "idx_plain_indexed_pair", columnList = "a, b"),
        uniqueConstraints = @UniqueConstraint(columnNames = ["a", "b"]))
class PlainIndexedPairItem {
    @Id
    Long id
    String a
    String b
}
