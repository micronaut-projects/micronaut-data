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
package io.micronaut.data.placeholders.jdbc.h2

import io.micronaut.context.ApplicationContext
import jakarta.persistence.GeneratedValue
import jakarta.persistence.Id
import jakarta.persistence.Entity
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import spock.lang.Specification

/**
 * The names of the unique constraints are only resolved when the unique constraints are generated and validated.
 */
class H2UniqueConstraintPlaceholderValidationSpec extends Specification {

    static final Map<String, Object> PROPERTIES = [
            'datasources.default.url'      : 'jdbc:h2:mem:uniquePlaceholder;LOCK_TIMEOUT=10000;DB_CLOSE_ON_EXIT=FALSE;DB_CLOSE_DELAY=-1',
            'datasources.default.username' : '',
            'datasources.default.password' : '',
            'datasources.default.dialect'  : 'H2',
            'datasources.default.driverClassName': 'org.h2.Driver',
            'datasources.default.packages' : H2UniqueConstraintPlaceholderValidationSpec.package.name
    ]

    void 'a unique constraint named with an absent property is skipped by the creation and the validation without the option'() {
        given:"The schema is created without the unique constraints"
        def context = ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'CREATE_DROP'])

        when:"The schema is validated without the unique constraints, uk.suffix has no value"
        ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        noExceptionThrown()

        when:"The unique constraints are validated"
        ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'VALIDATE',
                                             'datasources.default.schema-generate-unique-constraints': 'true']).close()

        then:"Their names need the property"
        def e = thrown(Exception)
        rootMessage(e).contains('uk.suffix')

        cleanup:
        context?.close()
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e
        while (current.cause != null) {
            current = current.cause
        }
        return current.message
    }
}

@Entity
@Table(name = "placeholder_unique_item", uniqueConstraints = @UniqueConstraint(name = 'uk_${uk.suffix}', columnNames = ["code"]))
class PlaceholderUniqueItem {
    @Id
    @GeneratedValue
    Long id
    String code
}
