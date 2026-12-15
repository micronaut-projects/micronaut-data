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

import io.micronaut.core.convert.ConversionService
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.jdbc.operations.JdbcRepositoryOperations
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.jdbc.mapper.SqlResultConsumer
import io.micronaut.data.jdbc.runtime.ConnectionCallback
import io.micronaut.data.model.runtime.PreparedQuery
import io.micronaut.data.runtime.mapper.ResultConsumer
import io.micronaut.data.runtime.operations.internal.query.BindableParametersStoredQuery
import spock.lang.Specification

import java.sql.ResultSet

class OracleChangeListenerEntityLoaderSpec extends Specification {
    private static final String QUERY = 'SELECT book_."ID",book_."TITLE" FROM "BOOK" book_ WHERE (ROWID = ?)'

    void "derives a ROWID IN batch query from the generated reload query"() {
        given:
        def loader = new OracleChangeListenerEntityLoader<>(operations(), LoaderBook, QUERY)

        expect:
        loader.batchQuery(3) == 'SELECT ROWIDTOCHAR(ROWID) AS MN_DCN_ROWID_,book_."ID",book_."TITLE" FROM "BOOK" book_ WHERE (ROWID IN (?,?,?))'
    }

    void "disables batching for a reload query of an unexpected shape: #query"() {
        expect:
        OracleChangeListenerEntityLoader.batchQueryParts(query) == null
        new OracleChangeListenerEntityLoader<>(operations(), LoaderBook, query).newBatch(['A', 'B']) == null

        where:
        query << [
            'SELECT * FROM BOOK WHERE ROWID = ?',
            'SELECT DISTINCT book_."ID" FROM BOOK book_ WHERE (ROWID = ?)',
            'SELECT book_."ID" FROM BOOK book_ WHERE (ROWID = ? AND book_."ID" = ?)',
            'SELECT book_."ID" FROM BOOK book_ WHERE (ROWID = ? OR ROWID = ?)',
            'WITH x AS (SELECT 1 FROM DUAL) SELECT book_."ID" FROM BOOK book_ WHERE (ROWID = ?)',
            'SELECT book_."ID" FROM BOOK book_ WHERE (book_."ID" = ?)',
            'SELECT book_."ID",book_."MN_DCN_ROWID_" FROM BOOK book_ WHERE (ROWID = ?)'
        ]
    }

    void "does not batch a single row"() {
        expect:
        new OracleChangeListenerEntityLoader<>(operations(), LoaderBook, QUERY).newBatch(['A']) == null
    }

    void "loads the rows of a notification with one query per chunk of 1000 ROWIDs"() {
        given:
        def operations = operations()
        def rowIds = (0..<2500).collect { "ROW$it".toString() }
        def database = rowIds.collectEntries { [(it): new LoaderBook(id: it.substring(3) as Long)] }
        def statements = recordStatements(operations, database)
        def loader = new OracleChangeListenerEntityLoader<>(operations, LoaderBook, QUERY)

        when:
        def entities = loader.reloadAll(rowIds)

        then:
        statements*.sql.collect { it.count('?') } == [1000, 1000, 500]
        statements*.boundRowIds.flatten() == rowIds
        entities.size() == 2500
        entities['ROW1234'].id == 1234L
        0 * operations.findOne(_)
        0 * operations.readEntity(*_)
    }

    void "batch loads once, hands out each row once, and reloads missing rows individually"() {
        given:
        def operations = operations()
        def first = new LoaderBook(id: 1)
        def second = new LoaderBook(id: 2)
        def statements = recordStatements(operations, [A: first, B: second])
        def loader = new OracleChangeListenerEntityLoader<>(operations, LoaderBook, QUERY)
        def batch = loader.newBatch(['A', 'B', 'C'] as LinkedHashSet)
        def individuallyLoaded = []
        operations.findOne(_) >> { args ->
            String rowId = null
            args[0].bindParameters([bindOne: { binding, value -> rowId = value }] as BindableParametersStoredQuery.Binder)
            individuallyLoaded << rowId
            null
        }

        when:
        def results = [batch.reload('A'), batch.reload('B'), batch.reload('C'), batch.reload('A')]

        then:
        statements.size() == 1
        results[0].is(first)
        results[1].is(second)
        results[2] == null
        results[3] == null
        individuallyLoaded == ['C', 'A']
    }

    void "falls back to individual reloads after a failed batch load"() {
        given:
        def operations = operations()
        def loader = new OracleChangeListenerEntityLoader<>(operations, LoaderBook, QUERY)
        def batch = loader.newBatch(['A', 'B'])
        def reloaded = new LoaderBook(id: 7)

        when:
        def first = batch.reload('A')
        def second = batch.reload('B')

        then:
        1 * operations.execute(_) >> { throw new DataAccessException('ORA-01410: invalid ROWID') }
        2 * operations.findOne(_) >> reloaded
        first.is(reloaded)
        second.is(reloaded)
    }

    private JdbcRepositoryOperations operations() {
        def operations = Mock(JdbcRepositoryOperations)
        operations.getEntity(LoaderBook) >> new RuntimePersistentEntity<>(LoaderBook)
        operations.conversionService >> ConversionService.SHARED
        operations
    }

    private List<Map> recordStatements(JdbcRepositoryOperations operations, Map<String, ?> database) {
        def statements = []
        operations.execute(_ as ConnectionCallback) >> { ConnectionCallback callback -> callback.call(null) }
        operations.findStream(_ as PreparedQuery) >> { PreparedQuery query ->
            def bound = []
            query.bindParameters([bindOne: { binding, value -> bound << value }] as BindableParametersStoredQuery.Binder)
            assert query.hasResultConsumer()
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

    @MappedEntity('BOOK')
    static class LoaderBook {
        @Id
        Long id
        String title
    }
}
