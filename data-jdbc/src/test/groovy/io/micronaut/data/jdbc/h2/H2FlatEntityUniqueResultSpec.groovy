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
package io.micronaut.data.jdbc.h2

import io.micronaut.context.annotation.Property
import io.micronaut.data.exceptions.NonUniqueResultException
import io.micronaut.data.jdbc.operations.DefaultJdbcRepositoryOperations
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Shared
import spock.lang.Specification

/**
 * With unique results required of findOne, a flat entity is rejected for a second row before any post load
 * listener runs, as with the general mapper.
 */
@MicronautTest(transactional = false)
@H2DBProperties
@Property(name = "datasources.default.unique-result-on-find-one", value = "true")
class H2FlatEntityUniqueResultSpec extends Specification {

    @Inject
    @Shared
    H2LoadCountedRepository repository

    @Inject
    @Shared
    DefaultJdbcRepositoryOperations operations

    void "a rejected findOne of a flat entity invokes no post load listener"() {
        given:
        repository.deleteAll()
        repository.save(new LoadCounted("twice"))
        repository.save(new LoadCounted("twice"))
        repository.save(new LoadCounted("once"))
        LoadCounted.LOADS.set(0)

        when:
        repository.findByName("twice")

        then:
        thrown(NonUniqueResultException)
        LoadCounted.LOADS.get() == 0

        when:
        def one = repository.findByName("once").get()

        then:
        one.name == "once"
        LoadCounted.LOADS.get() == 1

        when:
        def all = repository.findAll().toList()

        then:
        all.size() == 3
        LoadCounted.LOADS.get() == 4

        and: "the entity was read with the flat mapper"
        operations.flatEntityMappingPlans.containsKey(operations.getEntity(LoadCounted))
    }
}
