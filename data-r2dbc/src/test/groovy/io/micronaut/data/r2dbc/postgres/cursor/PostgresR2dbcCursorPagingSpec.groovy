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
package io.micronaut.data.r2dbc.postgres.cursor

import io.micronaut.context.ApplicationContext
import io.micronaut.core.annotation.Nullable
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.Query
import io.micronaut.data.model.CursoredPage
import io.micronaut.data.model.CursoredPageable
import io.micronaut.data.model.Sort
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import io.micronaut.data.r2dbc.postgres.PostgresTestPropertyProvider
import io.micronaut.data.repository.reactive.ReactorCrudRepository
import reactor.core.publisher.Mono
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * Pages an explicit query on PostgreSQL, whose numbered placeholders ({@code $1}, {@code $2}, ...) must continue after
 * the parameters that an IN list expands to.
 */
class PostgresR2dbcCursorPagingSpec extends Specification implements PostgresTestPropertyProvider {

    @Shared
    @AutoCleanup
    ApplicationContext ctx = ApplicationContext.run(getProperties())

    @Shared
    PgCursorRowRepository repository = ctx.getBean(PgCursorRowRepository)

    @Override
    List<String> packages() {
        return [getClass().package.name]
    }

    def cleanup() {
        repository.deleteAll().block()
    }

    void "an explicit query with an IN list numbers the cursor parameters after the expanded ones"() {
        given:
            def ids = repository.saveAll(["a", "b", "c", "d"].withIndex().collect { String name, int seq ->
                new PgCursorRow(name: name, seq: seq)
            }).collectList().block()*.id

        when: "two ranks and a name take \$1 to \$3, so the cursor of the second page is \$4"
            def first = repository.findNative([0, 1], "c", CursoredPageable.from(1, Sort.unsorted())).block()
            def second = repository.findNative([0, 1], "c", first.nextPageable()).block()
            def third = repository.findNative([0, 1], "c", second.nextPageable()).block()
            def back = repository.findNative([0, 1], "c", third.previousPageable()).block()

        then: "seq IN (0, 1) OR name = 'c' matches the first three rows"
            first.content*.id == [ids[0]]
            second.content*.id == [ids[1]]
            third.content*.id == [ids[2]]
            back.content*.id == [ids[1]]
    }
}

@R2dbcRepository(dialect = Dialect.POSTGRES)
interface PgCursorRowRepository extends ReactorCrudRepository<PgCursorRow, Long> {

    @Query(value = "SELECT * FROM pg_cursor_row pg_cursor_row_ WHERE pg_cursor_row_.seq IN (:ranks) OR pg_cursor_row_.name = :name",
        countQuery = "SELECT count(*) FROM pg_cursor_row pg_cursor_row_ WHERE pg_cursor_row_.seq IN (:ranks) OR pg_cursor_row_.name = :name")
    Mono<CursoredPage<PgCursorRow>> findNative(List<Integer> ranks, String name, CursoredPageable pageable)
}

@MappedEntity
class PgCursorRow {
    @Id
    @GeneratedValue
    Long id

    @Nullable
    String name

    int seq
}
