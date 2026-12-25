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
package io.micronaut.data.jdbc.oraclexe

import io.micronaut.context.ApplicationContext
import io.micronaut.data.exceptions.DataAccessException
import io.micronaut.data.exceptions.EmptyResultException
import io.micronaut.data.exceptions.OptimisticLockException
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Student
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

import java.time.LocalDateTime

class OracleXEReturningSpec extends Specification implements OracleTestPropertyProvider {

    @AutoCleanup
    @Shared
    ApplicationContext context = ApplicationContext.run(getProperties())

    @Shared
    OracleXEStudentReturningRepository students = context.getBean(OracleXEStudentReturningRepository)

    void "test #operation a versioned entity"() {
        given:
        def student = students.save(new Student("Before"))
        def version = student.version
        student.name = "After"

        when:
        def returned = call(students, student)

        then: "a delete of one entity returns the given entity, with the version set before the delete"
        returned.name == name
        returned.version == version + versions

        where:
        operation                    | name     | versions | call
        "update returning"           | "After"  | 1        | { repo, entity -> repo.updateReturning(entity) }
        "update returning several"   | "After"  | 1        | { repo, entity -> repo.updateReturning([entity])[0] }
        "delete returning"           | "After"  | 1        | { repo, entity -> repo.deleteReturning(entity) }
        "delete returning several"   | "Before" | 0        | { repo, entity -> repo.deleteReturning([entity])[0] }
    }

    void "test #operation a stale version"() {
        given:
        def student = students.save(new Student("Before"))
        def stale = students.findById(student.id).get()
        student.name = "Current"
        students.update(student)
        stale.name = "Stale"

        when:
        call(students, stale)

        then:
        thrown(OptimisticLockException)
        students.findById(student.id).get().name == "Current"

        where:
        operation                    | call
        "update returning"           | { repo, entity -> repo.updateReturning(entity) }
        "update returning several"   | { repo, entity -> repo.updateReturning([entity]) }
        "delete returning"           | { repo, entity -> repo.deleteReturning(entity) }
        "delete returning several"   | { repo, entity -> repo.deleteReturning([entity]) }
    }

    void "test #operation a missing entity fails"() {
        given:
        def repository = context.getBean(OracleXEAssignedIdReturningRepository)

        when:
        call(repository, new AssignedIdReturningEntity(100L, "Missing"))

        then: "as on PostgreSQL"
        def e = thrown(DataAccessException)
        e.message == "Returning clause produced no results"

        where:
        operation          | call
        "update returning" | { repo, entity -> repo.updateReturning(entity) }
        "delete returning" | { repo, entity -> repo.deleteReturning(entity) }
    }

    void "test a query that returns #result has no result for a missing row"() {
        when:
        call(context.getBean(OracleXEBookRepository))

        then:
        thrown(EmptyResultException)

        where:
        result                  | call
        "the updated entity"    | { it.customUpdateReturning(Long.MAX_VALUE, "Missing", 1, LocalDateTime.now()) }
        "a DTO"                 | { it.customUpdateReturningDto(Long.MAX_VALUE, "Missing", 1) }
        "several columns"       | { it.customDeleteReturningTitleAndPages(Long.MAX_VALUE) }
        "a property"            | { it.customDeleteReturningTitle(Long.MAX_VALUE) }
    }

    void "test a PL/SQL block that has several statements"() {
        given:
        def repository = context.getBean(OracleXEAssignedIdReturningRepository)
        repository.insertReturning(new AssignedIdReturningEntity(1L, "Before"))

        expect:
        repository.updateReturningWithBlock(new AssignedIdReturningEntity(1L, "After")).title == "After"
        repository.deleteReturningWithBlock(1L).title == "After"

        when: "the row of the entity is missing"
        repository.updateReturningWithBlock(new AssignedIdReturningEntity(1L, "Missing"))

        then:
        def e = thrown(DataAccessException)
        e.message == "Returning clause produced no results"

        when: "no row has the id"
        repository.deleteReturningWithBlock(1L)

        then:
        thrown(EmptyResultException)
    }

    void "test a semicolon in a literal"() {
        given:
        def repository = context.getBean(OracleXEAssignedIdReturningRepository)
        repository.insertReturning(new AssignedIdReturningEntity(2L, "Before"))

        expect:
        repository.updateReturningTitleWithSemicolon(2L) == "/*;"

        when: "the row is missing"
        repository.deleteById(2L)
        repository.updateReturningTitleWithSemicolon(2L)

        then:
        thrown(EmptyResultException)
    }
}
