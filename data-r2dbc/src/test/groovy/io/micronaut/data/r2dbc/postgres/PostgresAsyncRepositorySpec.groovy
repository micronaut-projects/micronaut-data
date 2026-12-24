/*
 * Copyright 2017-2020 original authors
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
package io.micronaut.data.r2dbc.postgres

import groovy.transform.Memoized
import io.micronaut.data.r2dbc.oraclexe.OracleBookAsyncRepository
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.repositories.BookAsyncRepository
import io.micronaut.data.tck.repositories.PersonAsyncRepository
import io.micronaut.data.tck.tests.AbstractAsyncRepositorySpec

class PostgresAsyncRepositorySpec extends AbstractAsyncRepositorySpec implements PostgresTestPropertyProvider {

    @Memoized
    @Override
    PersonAsyncRepository getPersonRepository() {
        return context.getBean(PostgresPersonAsyncRepository)
    }

    @Memoized
    @Override
    BookAsyncRepository getBookRepository() {
        return context.getBean(PostgresBookAsyncRepository)
    }

    void "test delete returning entities"() {
        given:
        def repository = context.getBean(PostgresAsyncAssignedIdReturningRepository)
        def entities = [1L, 2L, 3L].collect { new AssignedIdReturningEntity(it, "Entity " + it) }

        when:
        def inserted = repository.insertReturning(entities).toCompletableFuture().get()

        then:
        inserted*.title == ["Entity 1", "Entity 2", "Entity 3"]

        when:
        def deleted = repository.deleteReturning(inserted[0]).toCompletableFuture().get()
        def deletedAll = repository.deleteReturning(inserted[1..2]).toCompletableFuture().get()

        then:
        deleted.id == 1L
        deletedAll*.id as Set == [2L, 3L] as Set
        context.getBean(PostgresReactiveAssignedIdReturningRepository).count().block() == 0
    }
}
