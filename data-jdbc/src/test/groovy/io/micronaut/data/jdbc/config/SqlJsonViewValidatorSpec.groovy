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

import io.micronaut.data.annotation.JsonView
import io.micronaut.data.jdbc.oraclexe.jsonview.ApartmentView
import io.micronaut.data.jdbc.oraclexe.jsonview.Locker
import io.micronaut.data.jdbc.oraclexe.jsonview.LockerView
import io.micronaut.data.jdbc.oraclexe.jsonview.Supply
import io.micronaut.data.jdbc.oraclexe.jsonview.SupplyScalarIdView
import io.micronaut.data.jdbc.oraclexe.jsonview.SupplyView
import io.micronaut.data.jdbc.oraclexe.jsonview.Warehouse
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.query.builder.sql.SqlQueryBuilder
import io.micronaut.data.jdbc.oraclexe.jsonview.WarehouseId
import io.micronaut.data.jdbc.oraclexe.jsonview.WarehouseView
import io.micronaut.data.model.query.builder.sql.SqlSchemaUtils
import io.micronaut.data.model.runtime.RuntimePersistentEntity
import io.micronaut.data.model.query.builder.sql.validation.SchemaValidationResult
import io.micronaut.data.model.query.builder.sql.validation.SqlJsonViewValidator
import io.micronaut.data.model.schema.sql.SqlJsonViewMapping
import io.micronaut.data.model.schema.sql.metadata.SqlJsonViewMetadata
import spock.lang.Specification

import static io.micronaut.data.annotation.JsonView.Operation.DELETE
import static io.micronaut.data.annotation.JsonView.Operation.INSERT
import static io.micronaut.data.annotation.JsonView.Operation.UPDATE

class SqlJsonViewValidatorSpec extends Specification {

    static final Set<JsonView.Operation> ALL = [INSERT, UPDATE, DELETE] as Set

    // student { _id, address { street } (object), classes [ { id } ] (array) }
    static final SqlJsonViewMapping STUDENT = new SqlJsonViewMapping(null, 'student_view', table('STUDENT', null, false, ALL, ['_id': 'ID'], [
            table('ADDRESS', 'address', false, [INSERT, UPDATE] as Set, ['street': 'STREET'], []),
            table('CLASSES', 'classes', true, ALL, ['id': 'ID'], [])
    ]))

    void 'matching view has no differences'() {
        expect:
        with(validate(STUDENT, studentView())) {
            errors.isEmpty()
            warnings.isEmpty()
        }
    }

    void 'sub view operations are compared'() {
        given:"The address table allows deletes"
        def view = studentView(tables: [
                dbTable(0, null, 'STUDENT', null, ALL),
                dbTable(1, 0, 'ADDRESS', 'singleton', ALL),
                dbTable(2, 0, 'CLASSES', 'nested', ALL)])

        expect:
        with(validate(STUDENT, view)) {
            errors.isEmpty()
            warnings == ['JSON view [student_view] sub view [address] allows operations [UPDATE, INSERT, DELETE] but the view entity declares [UPDATE, INSERT]']
        }
    }

    void 'sub view under a different key or with a different relationship is an error'() {
        given:"The address under another key and the classes as an object"
        def view = studentView(
                tables: [
                        dbTable(0, null, 'STUDENT', null, ALL),
                        dbTable(1, 0, 'ADDRESS', 'singleton', [INSERT, UPDATE] as Set),
                        dbTable(2, 0, 'CLASSES', 'singleton', ALL)],
                links: [link('STUDENT', 'ADDRESS', 'homeAddress'), link('STUDENT', 'CLASSES', 'classes')])

        expect:
        with(validate(STUDENT, view)) {
            errors == [
                    'JSON view [student_view] sub view [address] of table [ADDRESS] not found',
                    'JSON view [student_view] sub view [classes] of table [CLASSES] is an object but the view entity maps it as an array'
            ]
            warnings == ['JSON view [student_view] sub view [homeAddress] of table [ADDRESS] is not mapped by the view entity']
        }
    }

    void 'the same table used twice in the view is matched by its fields'() {
        given:"The home and work addresses from the same table with different fields"
        def mapping = new SqlJsonViewMapping(null, 'person_view', table('PERSON', null, false, ALL, ['_id': 'ID'], [
                table('ADDRESS', 'home', false, ALL, ['street': 'STREET'], []),
                table('ADDRESS', 'work', false, ALL, ['city': 'CITY'], [])
        ]))
        def view = new SqlJsonViewMetadata('PERSON_VIEW', 'VALID',
                [dbTable(0, null, 'PERSON', null, ALL), dbTable(1, 0, 'ADDRESS', 'singleton', ALL), dbTable(2, 0, 'ADDRESS', 'singleton', ALL)],
                [field(0, '_id', 'ID'), field(1, 'city', 'CITY'), field(2, 'street', 'STREET')],
                [link('PERSON', 'ADDRESS', 'home'), link('PERSON', 'ADDRESS', 'work')])

        expect:
        with(validate(mapping, view)) {
            errors.isEmpty()
            warnings.isEmpty()
        }

        when:"A field of the second use is missing"
        view = new SqlJsonViewMetadata('PERSON_VIEW', 'VALID', view.tables(),
                [field(0, '_id', 'ID'), field(2, 'street', 'STREET')], view.links())

        then:
        validate(mapping, view).errors == ['JSON view [person_view] field [city] of table [ADDRESS] not found in sub view [work]']
    }

    void 'unnested sub view has no key'() {
        given:
        def mapping = new SqlJsonViewMapping(null, 'car_view', table('CAR', null, false, ALL, ['_id': 'ID'], [
                table('CAR_DETAILS', null, false, [INSERT, UPDATE] as Set, ['model': 'MODEL'], [])
        ]))
        def view = new SqlJsonViewMetadata('CAR_VIEW', 'VALID',
                [dbTable(0, null, 'CAR', null, ALL), dbTable(1, 0, 'CAR_DETAILS', 'singleton', [INSERT, UPDATE] as Set)],
                [field(0, '_id', 'ID'), field(1, 'model', 'MODEL')],
                [link('CAR', 'CAR_DETAILS', null)])

        expect:
        with(validate(mapping, view)) {
            errors.isEmpty()
            warnings.isEmpty()
        }
    }

    void 'the embedded id fields are mapped to the primary key columns and swapped columns are an error'() {
        given:"The view of an entity with the composite id (buildingId, flatId) stored in (BUILDING_ID, FLAT_ID)"
        def mapping = SqlSchemaUtils.getSqlJsonViewMapping(new RuntimePersistentEntity(ApartmentView))
        def tables = [dbTable(0, null, 'TBL_APARTMENT', null, ALL)]

        expect:"The embedded id fields have the columns used to create the view"
        mapping.root().fields().collect { [it.key(), it.column()?.toUpperCase()] } == [['buildingId', 'BUILDING_ID'], ['flatId', 'FLAT_ID']]

        and:
        with(validate(mapping, new SqlJsonViewMetadata('APARTMENT_VIEW', 'VALID', tables,
                [field(0, 'buildingId', 'BUILDING_ID'), field(0, 'flatId', 'FLAT_ID')], []))) {
            errors.isEmpty()
            warnings.isEmpty()
        }

        when:"The view stores the id fields in the swapped columns"
        def result = validate(mapping, new SqlJsonViewMetadata('APARTMENT_VIEW', 'VALID', tables,
                [field(0, 'buildingId', 'FLAT_ID'), field(0, 'flatId', 'BUILDING_ID')], []))

        then:
        result.errors.size() == 2
        result.errors[0].startsWith('JSON view [apartment_view] field [buildingId] of table [TBL_APARTMENT] is stored in column [FLAT_ID] but the view entity maps it to column [')
        result.errors[1].startsWith('JSON view [apartment_view] field [flatId] of table [TBL_APARTMENT] is stored in column [BUILDING_ID] but the view entity maps it to column [')
    }

    void 'the embedded id with a static field of an entity with a join table is mapped to the primary key columns of the entity table'() {
        given:"The view of an entity with a many-to-many join table and the composite id (regionId, siteId) declaring serialVersionUID"
        def mapping = SqlSchemaUtils.getSqlJsonViewMapping(new RuntimePersistentEntity(WarehouseView))
        def tables = [dbTable(0, null, 'TBL_WAREHOUSE', null, ALL)]

        expect:"The embedded id fields are the persistent properties stored in the columns of the entity table, not of its join table"
        WarehouseId.declaredFields.size() == 3
        mapping.root().fields().collect { [it.key(), it.column()?.toUpperCase()] } == [['regionId', 'REGION_ID'], ['siteId', 'SITE_ID'], ['name', 'NAME']]
        SqlSchemaUtils.jsonViewEmbeddedIdColumns(new RuntimePersistentEntity(Warehouse), new RuntimePersistentEntity(WarehouseView).identity)
                .collectEntries { k, v -> [k, v.toUpperCase()] } == [regionId: 'REGION_ID', siteId: 'SITE_ID']

        and:"The view as created is valid"
        with(validate(mapping, new SqlJsonViewMetadata('WAREHOUSE_VIEW', 'VALID', tables,
                [field(0, 'regionId', 'REGION_ID'), field(0, 'siteId', 'SITE_ID'), field(0, 'name', 'NAME')], []))) {
            errors.isEmpty()
            warnings.isEmpty()
        }
    }

    void 'the embedded id of a view over an entity with two @Id properties is mapped to both primary key columns'() {
        given:"The entity declares the two @Id properties rowNo and slotNo, the view exposes them through one embedded id"
        def entity = new RuntimePersistentEntity(Locker)
        def viewEntity = new RuntimePersistentEntity(LockerView)

        when:
        def mapping = SqlSchemaUtils.getSqlJsonViewMapping(viewEntity)
        def ddl = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(viewEntity).find { it.contains('DUALITY VIEW') }

        then:"Both backing columns are part of the view"
        !entity.hasIdentity()
        entity.identityProperties*.name == ['rowNo', 'slotNo']
        mapping.root().fields().collect { [it.key(), it.column()?.toUpperCase()] } == [['rowNo', 'ROW_NO'], ['slotNo', 'SLOT_NO'], ['label', 'LABEL']]
        ddl.contains("'_id': {'rowNo': lk.\"ROW_NO\", 'slotNo': lk.\"SLOT_NO\"}")

        and:"The view as created is valid"
        with(validate(mapping, new SqlJsonViewMetadata('LOCKER_VIEW', 'VALID', [dbTable(0, null, 'TBL_LOCKER', null, ALL)],
                [field(0, 'rowNo', 'ROW_NO'), field(0, 'slotNo', 'SLOT_NO'), field(0, 'label', 'LABEL')], []))) {
            errors.isEmpty()
            warnings.isEmpty()
        }
    }

    void 'the embedded id #viewType.simpleName of two associations whose target ids have the same name keeps the association paths'() {
        given:"The composite id (supplier, product) stored in the foreign key columns of supplier.id and product.id"
        def viewEntity = new RuntimePersistentEntity(viewType)

        when:
        def columns = SqlSchemaUtils.jsonViewEmbeddedIdColumns(new RuntimePersistentEntity(Supply), viewEntity.identity)
                .collectEntries { k, v -> [k, v.toUpperCase()] }
        def mapping = SqlSchemaUtils.getSqlJsonViewMapping(viewEntity)
        def ddl = new SqlQueryBuilder(Dialect.ORACLE).buildCreateTableStatements(viewEntity).find { it.contains('DUALITY VIEW') }

        then:"Each association is keyed by its own column"
        columns == [supplier: 'SUPPLIER_ID', product: 'PRODUCT_ID']
        mapping.root().fields().collect { [it.key(), it.column()?.toUpperCase()] } == [['supplier', 'SUPPLIER_ID'], ['product', 'PRODUCT_ID'], ['quantity', 'QUANTITY']]
        ddl.contains("'_id': {'supplier': sp.\"SUPPLIER_ID\", 'product': sp.\"PRODUCT_ID\"}")

        and:"The view as created is valid"
        with(validate(mapping, new SqlJsonViewMetadata(mapping.name().toUpperCase(), 'VALID', [dbTable(0, null, 'TBL_SUPPLY', null, ALL)],
                [field(0, 'supplier', 'SUPPLIER_ID'), field(0, 'product', 'PRODUCT_ID'), field(0, 'quantity', 'QUANTITY')], []))) {
            errors.isEmpty()
            warnings.isEmpty()
        }

        where:"The view embedded id has the associations of the entity id, or scalar fields for them"
        viewType << [SupplyView, SupplyScalarIdView]
    }

    void 'a JSON key stored in more columns of a table and a generated field are matched'() {
        given:"The top level label and the label of an embedded object, and a generated total without a column"
        def mapping = new SqlJsonViewMapping(null, 'parcel_view', new SqlJsonViewMapping.Table('PARCEL', null, false, ALL, [
                new SqlJsonViewMapping.Field('PARCEL', '_id', 'ID'),
                new SqlJsonViewMapping.Field('PARCEL', 'label', 'PARCEL_LABEL'),
                new SqlJsonViewMapping.Field('PARCEL', 'label', 'LABEL'),
                new SqlJsonViewMapping.Field('PARCEL', 'total', null)
        ], []))
        def tables = [dbTable(0, null, 'PARCEL', null, ALL)]

        expect:
        with(validate(mapping, new SqlJsonViewMetadata('PARCEL_VIEW', 'VALID', tables,
                [field(0, '_id', 'ID'), field(0, 'label', 'LABEL'), field(0, 'label', 'PARCEL_LABEL'), field(0, 'total', null)], []))) {
            errors.isEmpty()
            warnings.isEmpty()
        }

        when:"The label of the embedded object is stored in another column, and the generated field is missing"
        def result = validate(mapping, new SqlJsonViewMetadata('PARCEL_VIEW', 'VALID', tables,
                [field(0, '_id', 'ID'), field(0, 'label', 'NAME'), field(0, 'label', 'PARCEL_LABEL')], []))

        then:
        result.errors == [
                'JSON view [parcel_view] field [label] of table [PARCEL] is stored in column [NAME, PARCEL_LABEL] but the view entity maps it to column [LABEL]',
                'JSON view [parcel_view] field [total] of table [PARCEL] not found'
        ]
    }

    private static SchemaValidationResult validate(SqlJsonViewMapping mapping, SqlJsonViewMetadata metadata) {
        def result = new SchemaValidationResult()
        SqlJsonViewValidator.validate(mapping, metadata, result)
        return result
    }

    private static SqlJsonViewMetadata studentView(Map<String, Object> overrides = [:]) {
        return new SqlJsonViewMetadata('STUDENT_VIEW', 'VALID',
                overrides.tables as List ?: [
                        dbTable(0, null, 'STUDENT', null, ALL),
                        dbTable(1, 0, 'ADDRESS', 'singleton', [INSERT, UPDATE] as Set),
                        dbTable(2, 0, 'CLASSES', 'nested', ALL)],
                [field(0, '_id', 'ID'), field(1, 'street', 'STREET'), field(2, 'id', 'ID')],
                overrides.links as List ?: [link('STUDENT', 'ADDRESS', 'address'), link('STUDENT', 'CLASSES', 'classes')])
    }

    private static SqlJsonViewMapping.Table table(String name, String key, boolean nested, Set<JsonView.Operation> operations,
                                                  Map<String, String> fields, List<SqlJsonViewMapping.Table> children) {
        return new SqlJsonViewMapping.Table(name, key, nested, operations,
                fields.collect { new SqlJsonViewMapping.Field(name, it.key, it.value) }, children)
    }

    private static SqlJsonViewMetadata.Table dbTable(int number, Integer parentNumber, String name, String relationship,
                                                     Set<JsonView.Operation> operations) {
        return new SqlJsonViewMetadata.Table(number, parentNumber, name, relationship,
                operations.contains(INSERT), operations.contains(UPDATE), operations.contains(DELETE))
    }

    private static SqlJsonViewMetadata.Field field(int tableNumber, String key, String column) {
        return new SqlJsonViewMetadata.Field(tableNumber, key, column)
    }

    private static SqlJsonViewMetadata.Link link(String parent, String child, String key) {
        return new SqlJsonViewMetadata.Link(parent, child, key)
    }
}
