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
package io.micronaut.data.jdbc.config

import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.data.jdbc.oraclexe.jsonview.AirplaneView
import io.micronaut.data.jdbc.oraclexe.jsonview.ApartmentView
import io.micronaut.data.jdbc.oraclexe.jsonview.BuildingDeleteOnlyApartmentsView
import io.micronaut.data.jdbc.oraclexe.jsonview.WarehouseView
import io.micronaut.data.jdbc.oraclexe.jsonview.LockerView
import io.micronaut.data.jdbc.oraclexe.jsonview.SupplyScalarIdView
import io.micronaut.data.jdbc.oraclexe.jsonview.SupplyView
import io.micronaut.data.jdbc.oraclexe.jsonview.BuildingView
import io.micronaut.data.jdbc.oraclexe.jsonview.ClubView
import io.micronaut.data.jdbc.oraclexe.jsonview.CarView
import io.micronaut.data.jdbc.oraclexe.jsonview.CrocodileView
import io.micronaut.data.jdbc.oraclexe.jsonview.ParcelView
import io.micronaut.data.jdbc.oraclexe.jsonview.PersonView
import io.micronaut.data.jdbc.oraclexe.jsonview.ProductView
import io.micronaut.data.jdbc.oraclexe.jsonview.ShelfView
import io.micronaut.data.jdbc.oraclexe.jsonview.StudentView
import io.micronaut.data.jdbc.oraclexe.jsonview.TeacherView
import io.micronaut.data.jdbc.oraclexe.jsonview.TenantView
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationResult
import io.micronaut.data.model.query.builder.sql.validation.SqlJsonViewValidator
import io.micronaut.data.model.runtime.RuntimeEntityRegistry
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import javax.sql.DataSource

/**
 * Validates the JSON relational duality views created by the schema generation of the {@code oracle-jsonview} environment
 * against the metadata read from the Oracle dictionary: the view table trees must match without any difference.
 */
@MicronautTest(environments = ["oracle-jsonview"])
class OracleJsonViewMetadataSpec extends Specification {

    @Inject
    DataSource dataSource

    @Inject
    RuntimeEntityRegistry runtimeEntityRegistry

    void 'created JSON view #viewType.simpleName matches its mapping without warnings'() {
        given:
        def mapping = SqlSchemaUtils.getSqlJsonViewMapping(runtimeEntityRegistry.getEntity(viewType))
        def result = new SchemaValidationResult()

        when:
        DelegatingDataSource.unwrapDataSource(dataSource).connection.withCloseable { connection ->
            def views = new JdbcSchemaMetadataReader(connection, Dialect.ORACLE).readJsonDualityViews(null)
            SqlJsonViewValidator.validate(mapping, views[mapping.name().toLowerCase()], result)
        }

        then:
        result.errors.isEmpty()
        result.warnings.isEmpty()

        where:
        viewType << [StudentView, TeacherView, CarView, BuildingView, CrocodileView, PersonView, AirplaneView, ApartmentView,
                     ShelfView, ClubView, ProductView, ParcelView, TenantView, BuildingDeleteOnlyApartmentsView, WarehouseView, LockerView, SupplyView, SupplyScalarIdView]
    }

    void 'the sub view tree of the view entity mirrors the created view'() {
        when:
        def root = SqlSchemaUtils.getSqlJsonViewMapping(runtimeEntityRegistry.getEntity(BuildingView)).root()

        then:"A many-to-many is the array of the join table rows, each with the unnested associated row"
        root.children().size() == 1
        root.children()[0].table().equalsIgnoreCase('building_apartment')
        root.children()[0].key() == 'apartments'
        root.children()[0].nested()
        root.children()[0].children()[0].table() == 'TBL_APARTMENT'
        root.children()[0].children()[0].key() == null
        !root.children()[0].children()[0].nested()
    }

    void 'generated, hidden and embedded fields of the view entity are mapped like the created view'() {
        when:
        def product = SqlSchemaUtils.getSqlJsonViewMapping(runtimeEntityRegistry.getEntity(ProductView)).root()
        def parcel = SqlSchemaUtils.getSqlJsonViewMapping(runtimeEntityRegistry.getEntity(ParcelView)).root()

        then:"A generated field has no column, the hidden fields are mapped"
        product.fields().collect { [it.key(), it.column()?.toUpperCase()] }.containsAll([
                ['total', null], ['label', null], ['price', 'PRICE'], ['quantity', 'QUANTITY']
        ])

        and:"The embedded fields are stored in the columns named after their embedded path"
        parcel.fields().collect { [it.key(), it.column()?.toUpperCase()] } == [
                ['_id', 'ID'], ['label', 'PARCEL_LABEL'], ['label', 'LABEL'], ['city', 'DEST_CITY'], ['sender', 'SENDER']
        ]
    }
}
