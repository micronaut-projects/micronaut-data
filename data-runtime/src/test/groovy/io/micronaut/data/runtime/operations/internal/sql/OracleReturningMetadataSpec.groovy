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
package io.micronaut.data.runtime.operations.internal.sql

import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.tck.entities.AssignedIdReturningEntity
import io.micronaut.data.tck.entities.Shipment
import spock.lang.Specification

class OracleReturningMetadataSpec extends Specification {

    void "finds the id of #type.simpleName in #columns"() {
        expect:
        OracleReturningMetadata.create(columns).identityColumnIndexes(new RuntimePersistentEntity<>(type)) == indexes

        where:
        type                      | columns                                  || indexes
        AssignedIdReturningEntity | ['"TITLE"', '"ID"']                      || [1]
        AssignedIdReturningEntity | ['title', 'id']                          || [1]
        AssignedIdReturningEntity | ['TITLE', 'ID']                          || [1]
        AssignedIdReturningEntity | ['"TITLE"']                              || []
        Shipment                  | ['"SP_COUNTRY"', '"FIELD"', '"SP_CITY"'] || [0, 2]
    }
}
