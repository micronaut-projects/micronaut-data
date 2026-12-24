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

import io.micronaut.data.r2dbc.AbstractDeleteReturningSpec
import io.micronaut.data.r2dbc.DeleteReturningRepository
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Student

class OracleXEDeleteReturningSpec extends AbstractDeleteReturningSpec implements OracleXETestPropertyProvider {

    @Override
    DeleteReturningRepository<AssignedIdReturningEntity> getRepository() {
        return context.getBean(OracleAssignedIdDeleteReturningRepository)
    }

    @Override
    DeleteReturningRepository<Student> getVersionedRepository() {
        return context.getBean(OracleStudentDeleteReturningRepository)
    }

    void "test delete returning with a PL/SQL block that has several statements"() {
        given:
        repository.save(new AssignedIdReturningEntity(1L, "One")).block()

        expect:
        repository.deleteReturningWithBlock(new AssignedIdReturningEntity(1L, "Given")).block().title == "One"
        removals == ["pre Given", "post One"]

        when: "the row is missing"
        removals.clear()
        def deleted = repository.deleteReturningWithBlock(new AssignedIdReturningEntity(1L, "Given")).block()

        then:
        deleted == null
        removals == ["pre Given"]
    }
}
