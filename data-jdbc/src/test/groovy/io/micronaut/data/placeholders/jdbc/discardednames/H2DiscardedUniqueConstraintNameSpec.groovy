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
package io.micronaut.data.placeholders.jdbc.discardednames

import io.micronaut.context.ApplicationContext
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import spock.lang.Specification

/**
 * The names of the unique constraints that the schema creation discards are not resolved by the validation, they can
 * be placeholders without a value.
 */
class H2DiscardedUniqueConstraintNameSpec extends Specification {

    static final Map<String, Object> PROPERTIES = [
            'datasources.default.url'      : 'jdbc:h2:mem:discardedUniqueNames;LOCK_TIMEOUT=10000;DB_CLOSE_ON_EXIT=FALSE;DB_CLOSE_DELAY=-1',
            'datasources.default.username' : '',
            'datasources.default.password' : '',
            'datasources.default.dialect'  : 'H2',
            'datasources.default.driverClassName': 'org.h2.Driver',
            'datasources.default.packages' : H2DiscardedUniqueConstraintNameSpec.package.name,
            'datasources.default.schema-generate-unique-constraints': 'true'
    ]

    void 'the schema is created and validated without the values of the discarded names'() {
        given:"The unique constraint names have no value"
        def context = ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'CREATE_DROP'])
        def registry = context.getBean(RuntimeEntityRegistry)

        expect:"Only the merged constraint is in the mapping, the creation discards its name"
        [MergedNameItem, DuplicatedNameItem, PrimaryKeyNameItem, CoveredNameItem].collectEntries { type ->
            [type.simpleName, SqlSchemaUtils.getSqlTableMappings(registry.getEntity(type), Dialect.H2).first().uniqueConstraints()*.name()]
        } == [
                MergedNameItem    : ['${uk.merged}'],
                DuplicatedNameItem: ['uk_duplicated_code'],
                PrimaryKeyNameItem: [],
                CoveredNameItem   : []
        ]
        SqlSchemaUtils.withMergedUniqueConstraintNames(SqlSchemaUtils.getSqlTableMappings(registry.getEntity(MergedNameItem), Dialect.H2).first())
                .uniqueConstraints()*.name() == ['idx_merged_email']

        when:"The created schema is validated"
        ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        noExceptionThrown()

        cleanup:
        context?.close()
    }
}

@Entity
@Table(name = "merged_name_item", indexes = @Index(name = "idx_merged_email", columnList = "email"),
        uniqueConstraints = @UniqueConstraint(name = '${uk.merged}', columnNames = "email"))
class MergedNameItem {
    @Id
    Long id
    String email
}

@Entity
@Table(name = "duplicated_name_item", uniqueConstraints = [
        @UniqueConstraint(name = "uk_duplicated_code", columnNames = "code"),
        @UniqueConstraint(name = '${uk.duplicated}', columnNames = "code")
])
class DuplicatedNameItem {
    @Id
    Long id
    @Column(unique = true)
    String code
}

@Entity
@Table(name = "primary_key_name_item", uniqueConstraints = @UniqueConstraint(name = '${uk.primary}', columnNames = "id"))
class PrimaryKeyNameItem {
    @Id
    Long id
    String code
}

@Entity
@Table(name = "covered_name_item", indexes = @Index(name = "idx_covered_email", columnList = "email", unique = true),
        uniqueConstraints = @UniqueConstraint(name = '${uk.covered}', columnNames = "email"))
class CoveredNameItem {
    @Id
    Long id
    String email
}
