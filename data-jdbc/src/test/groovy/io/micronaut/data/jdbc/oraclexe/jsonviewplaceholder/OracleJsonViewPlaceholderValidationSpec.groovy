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
package io.micronaut.data.jdbc.oraclexe.jsonviewplaceholder

import io.micronaut.context.ApplicationContext
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.JsonView
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationException
import spock.lang.Specification

import javax.sql.DataSource

/**
 * A JSON relational duality view whose schema and name are property placeholders is validated with the resolved names,
 * the same as the names of the created view.
 */
class OracleJsonViewPlaceholderValidationSpec extends Specification {

    static final Map<String, Object> PROPERTIES = [
            'datasources.default.db-type'  : 'oracle',
            'datasources.default.dialect'  : 'ORACLE',
            'datasources.default.packages' : OracleJsonViewPlaceholderValidationSpec.package.name,
            'placeholder-view.name'        : 'placeholder_item_view',
    ]

    void 'a JSON view created with property placeholders is valid'() {
        given:"The schema of the view is the schema of the user, as stored by Oracle"
        def context = ApplicationContext.run(PROPERTIES + ['datasources.default.schema-generate': 'NONE'])
        def dataSource = DelegatingDataSource.unwrapDataSource(context.getBean(DataSource))
        def properties = PROPERTIES + ['placeholder-view.schema': context.getRequiredProperty('datasources.default.username', String).toUpperCase(Locale.ENGLISH)]

        when:"The schema is created, then validated"
        ApplicationContext.run(properties + ['datasources.default.schema-generate': 'CREATE']).close()
        ApplicationContext.run(properties + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:
        noExceptionThrown()
        viewName(dataSource) != null

        when:"The view is missing"
        execute(dataSource, "DROP VIEW \"${viewName(dataSource)}\"")
        ApplicationContext.run(properties + ['datasources.default.schema-generate': 'VALIDATE']).close()

        then:"It is reported under its resolved name"
        def e = thrown(Exception)
        findValidationException(e).message.contains("Expected JSON view [${properties['placeholder-view.schema']}.placeholder_item_view] not found")

        cleanup:
        if (dataSource != null) {
            execute(dataSource, "DROP VIEW \"${viewName(dataSource)}\"", true)
            execute(dataSource, 'DROP TABLE PLACEHOLDER_ITEM PURGE', true)
        }
        context?.close()
    }

    private static void execute(DataSource dataSource, String sql, boolean ignoreFailure = false) {
        try {
            dataSource.connection.withCloseable { connection ->
                connection.prepareStatement(sql).withCloseable { it.execute() }
            }
        } catch (Exception e) {
            if (!ignoreFailure) {
                throw e
            }
        }
    }

    /**
     * @return The name of the created view as stored by Oracle, the resolved placeholder keeps its case
     */
    private static String viewName(DataSource dataSource) {
        dataSource.connection.withCloseable { connection ->
            connection.prepareStatement("SELECT VIEW_NAME FROM USER_JSON_DUALITY_VIEWS WHERE UPPER(VIEW_NAME) = 'PLACEHOLDER_ITEM_VIEW'").withCloseable { statement ->
                statement.executeQuery().withCloseable { resultSet ->
                    resultSet.next() ? resultSet.getString(1) : null
                }
            }
        }
    }

    private static SchemaValidationException findValidationException(Throwable e) {
        Throwable current = e
        while (current != null) {
            if (current instanceof SchemaValidationException) {
                return current
            }
            current = current.cause
        }
        throw new AssertionError("SchemaValidationException expected", e)
    }
}

@MappedEntity('placeholder_item')
class PlaceholderItem {
    @Id
    Long id
    String name
}

@JsonView(value = '${placeholder-view.name}', schema = '${placeholder-view.schema}', entity = PlaceholderItem)
class PlaceholderItemView {
    @Id
    Long id
    String name
}
