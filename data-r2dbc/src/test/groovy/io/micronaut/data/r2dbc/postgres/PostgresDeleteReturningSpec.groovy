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
package io.micronaut.data.r2dbc.postgres

import io.micronaut.data.r2dbc.AbstractDeleteReturningSpec
import io.micronaut.data.r2dbc.DeleteReturningRepository
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Student

class PostgresDeleteReturningSpec extends AbstractDeleteReturningSpec implements PostgresTestPropertyProvider {

    @Override
    DeleteReturningRepository<AssignedIdReturningEntity> getRepository() {
        return context.getBean(PostgresAssignedIdDeleteReturningRepository)
    }

    @Override
    DeleteReturningRepository<Student> getVersionedRepository() {
        return context.getBean(PostgresStudentDeleteReturningRepository)
    }

    void "test #style delete returning several entities with a query of its own runs it for each"() {
        given:
        def entities = (1L..3L).collect { new AssignedIdReturningEntity(it, "Entity " + it) }
        repository.saveAll(entities).collectList().block()

        when:
        def deleted = call(repository, entities.take(2))

        then:
        deleted*.title == ["Entity 1", "Entity 2"]
        removals == ["pre Entity 1", "post Entity 1", "pre Entity 2", "post Entity 2"]
        repository.findAll().collectList().block()*.id == [3L]

        where:
        style      | call
        "reactive" | { repo, all -> repo.deleteReturningWithQuery(all).collectList().block() }
        "async"    | { repo, all -> get(repo.removeReturningWithQuery(all)) }
    }
}
