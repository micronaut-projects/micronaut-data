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
package io.micronaut.data.r2dbc.oraclexe

import io.micronaut.data.r2dbc.AbstractUpdateReturningSpec
import io.micronaut.data.r2dbc.UpdateReturningRepository
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Book
import io.micronaut.data.tck.entities.Student

import java.time.LocalDateTime

class OracleXEUpdateReturningSpec extends AbstractUpdateReturningSpec implements OracleXETestPropertyProvider {

    @Override
    UpdateReturningRepository<AssignedIdReturningEntity> getRepository() {
        return context.getBean(OracleAssignedIdUpdateReturningRepository)
    }

    @Override
    UpdateReturningRepository<Student> getVersionedRepository() {
        return context.getBean(OracleStudentUpdateReturningRepository)
    }

    void "test a query that returns the changed row gives an empty result for a missing row"() {
        given:
        def books = context.getBean(OracleReactiveBookRepository)

        expect:
        books.customUpdateReturning(Long.MAX_VALUE, "Missing", 1, LocalDateTime.now()).block() == null
        books.customUpdateReturningDto(Long.MAX_VALUE, "Missing", 1).block() == null
        books.customDeleteReturningTitleAndPages(Long.MAX_VALUE).block() == null
        books.customDeleteReturningTitle(Long.MAX_VALUE).block() == null
    }

    void "test a query that returns an entity calls its load listeners"() {
        given:
        def books = context.getBean(OracleReactiveBookRepository)
        def book = books.save(new Book(title: "Before", totalPages: 1)).block()

        when:
        def updated = books.customUpdateReturning(book.id, "After", 2, LocalDateTime.now()).block()

        then:
        updated.title == "After"
        updated.postLoad == 1

        cleanup:
        books.deleteById(book.id).block()
    }

    void "test a PL/SQL block that has several statements"() {
        given:
        repository.save(new AssignedIdReturningEntity(1L, "Before")).block()

        expect:
        repository.updateReturningWithBlock(new AssignedIdReturningEntity(1L, "After")).block().title == "After"
        repository.deleteReturningWithBlock(1L).block().title == "After"

        and: "the row is missing"
        repository.updateReturningWithBlock(new AssignedIdReturningEntity(1L, "Missing")).block() == null
        repository.deleteReturningWithBlock(1L).block() == null
    }
}
