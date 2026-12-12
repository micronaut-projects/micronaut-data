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
package io.micronaut.data.processor.visitors

import io.micronaut.data.annotation.Query
import io.micronaut.data.annotation.QueryResult
import io.micronaut.data.model.JsonDataType
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.query.builder.sql.Dialect

import static io.micronaut.data.processor.visitors.TestUtils.getCountQuery
import static io.micronaut.data.processor.visitors.TestUtils.getQuery

class NestedJsonQueryResultSpec extends AbstractDataSpec {

    void "test PostgreSQL auto-generated nested JSON query with independent to-many joins"() {
        given:
        def repository = buildRepository('test.ParentRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.model.query.builder.sql.Dialect;

@io.micronaut.data.jdbc.annotation.JdbcRepository(dialect = Dialect.POSTGRES)
interface ParentRepository extends CrudRepository<Parent, Long> {

    @Override
    @Join(value = "children", alias = "c_", type = Join.Type.LEFT_FETCH)
    @Join(value = "tags", alias = "t_", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<Parent> findAll();
}

@MappedEntity("bench_parent")
class Parent {
    @Id
    @GeneratedValue
    private Long id;
    private String name;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<Child> children;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<Tag> tags;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Child> getChildren() { return children; }
    public void setChildren(List<Child> children) { this.children = children; }
    public List<Tag> getTags() { return tags; }
    public void setTags(List<Tag> tags) { this.tags = tags; }
}

@MappedEntity("bench_child")
class Child {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    private Integer ord;

    @Relation(Relation.Kind.MANY_TO_ONE)
    private Parent parent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getOrd() { return ord; }
    public void setOrd(Integer ord) { this.ord = ord; }
    public Parent getParent() { return parent; }
    public void setParent(Parent parent) { this.parent = parent; }
}

@MappedEntity("bench_tag")
class Tag {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    private Integer ord;

    @Relation(Relation.Kind.MANY_TO_ONE)
    private Parent parent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getOrd() { return ord; }
    public void setOrd(Integer ord) { this.ord = ord; }
    public Parent getParent() { return parent; }
    public void setParent(Parent parent) { this.parent = parent; }
}
""")
        def query = repository.getRequiredMethod("findAll").stringValue(Query).get()

        expect:
        // Root FROM must not have outer LEFT JOINs that cause Cartesian product
        !query.contains('FROM "bench_parent" parent_ LEFT JOIN')
        query.startsWith('SELECT json_build_object(')
        query.contains("'id', parent_.\"id\"")
        query.contains("'name', parent_.\"name\"")
        query.contains("'children', (SELECT COALESCE(json_agg(json_build_object('id', c_.\"id\", 'name', c_.\"name\", 'ord', c_.\"ord\") ORDER BY c_.\"ord\"), json_build_array()) FROM \"bench_child\" c_ WHERE c_.\"parent_id\" = parent_.\"id\")")
        query.contains("'tags', (SELECT COALESCE(json_agg(json_build_object('id', t_.\"id\", 'name', t_.\"name\", 'ord', t_.\"ord\") ORDER BY t_.\"ord\"), json_build_array()) FROM \"bench_tag\" t_ WHERE t_.\"parent_id\" = parent_.\"id\")")
        query.endsWith(') AS "DATA" FROM "bench_parent" parent_')
    }

    void "test Oracle auto-generated nested JSON query with native OSON and text return types"() {
        given:
        def repository = buildRepository('test.OracleParentRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.model.JsonDataType;
import io.micronaut.data.model.query.builder.sql.Dialect;

@io.micronaut.data.jdbc.annotation.JdbcRepository(dialect = Dialect.ORACLE)
interface OracleParentRepository extends CrudRepository<ParentEntity, Long> {

    @Override
    @Join(value = "children", alias = "c_", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON, jsonDataType = JsonDataType.DEFAULT)
    List<ParentEntity> findAll();

    @Join(value = "children", alias = "c_", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON, jsonDataType = JsonDataType.STRING)
    List<ParentEntity> findByName(String name);

    @Join(value = "children", alias = "c_", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON, jsonDataType = JsonDataType.BLOB)
    Optional<ParentEntity> findById(Long id);
}

@MappedEntity("PARENT_ENTITY")
class ParentEntity {
    @Id
    @GeneratedValue
    private Long id;
    private String name;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<ChildEntity> children;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<ChildEntity> getChildren() { return children; }
    public void setChildren(List<ChildEntity> children) { this.children = children; }
}

@MappedEntity("CHILD_ENTITY")
class ChildEntity {
    @Id
    @GeneratedValue
    private Long id;
    private String name;

    @Relation(Relation.Kind.MANY_TO_ONE)
    private ParentEntity parent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public ParentEntity getParent() { return parent; }
    public void setParent(ParentEntity parent) { this.parent = parent; }
}
""")
        def findAllQuery = repository.getRequiredMethod("findAll").stringValue(Query).get()
        def findByNameQuery = repository.getRequiredMethod("findByName", String).stringValue(Query).get()
        def findByIdQuery = repository.getRequiredMethod("findById", Long).stringValue(Query).get()

        expect:
        // Native JSON: RETURNING JSON
        findAllQuery.startsWith('SELECT JSON_OBJECT(')
        findAllQuery.contains("'children' VALUE (SELECT COALESCE(JSON_ARRAYAGG(JSON_OBJECT('id' VALUE c_.\"ID\", 'name' VALUE c_.\"NAME\" RETURNING JSON) RETURNING JSON), JSON_ARRAY(RETURNING JSON)) FROM \"CHILD_ENTITY\" c_ WHERE c_.\"PARENT_ID\" = parent_entity_.\"ID\")")
        findAllQuery.contains('RETURNING JSON) AS "DATA" FROM "PARENT_ENTITY" parent_entity_')

        // Text CLOB: RETURNING CLOB at root, RETURNING JSON inside
        findByNameQuery.startsWith('SELECT JSON_OBJECT(')
        findByNameQuery.contains("'children' VALUE (SELECT COALESCE(JSON_ARRAYAGG(JSON_OBJECT('id' VALUE c_.\"ID\", 'name' VALUE c_.\"NAME\" RETURNING JSON) RETURNING JSON), JSON_ARRAY(RETURNING JSON)) FROM \"CHILD_ENTITY\" c_ WHERE c_.\"PARENT_ID\" = parent_entity_.\"ID\")")
        findByNameQuery.contains('RETURNING CLOB) AS "DATA" FROM "PARENT_ENTITY" parent_entity_ WHERE (parent_entity_."NAME" = ?)')

        // BLOB: RETURNING BLOB at root, RETURNING JSON inside
        findByIdQuery.startsWith('SELECT JSON_OBJECT(')
        findByIdQuery.contains("'children' VALUE (SELECT COALESCE(JSON_ARRAYAGG(JSON_OBJECT('id' VALUE c_.\"ID\", 'name' VALUE c_.\"NAME\" RETURNING JSON) RETURNING JSON), JSON_ARRAY(RETURNING JSON)) FROM \"CHILD_ENTITY\" c_ WHERE c_.\"PARENT_ID\" = parent_entity_.\"ID\")")
        findByIdQuery.contains('RETURNING BLOB) AS "DATA" FROM "PARENT_ENTITY" parent_entity_ WHERE (parent_entity_."ID" = ?)')
    }

    void "test nested associations and to-one relationships"() {
        given:
        def repository = buildRepository('test.CompanyRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.model.query.builder.sql.Dialect;

@io.micronaut.data.jdbc.annotation.JdbcRepository(dialect = Dialect.POSTGRES)
interface CompanyRepository extends CrudRepository<Company, Long> {

    @Join(value = "address", type = Join.Type.LEFT_FETCH)
    @Join(value = "departments", type = Join.Type.LEFT_FETCH)
    @Join(value = "departments.employees", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Optional<Company> findById(Long id);
}

@MappedEntity("company")
class Company {
    @Id
    @GeneratedValue
    private Long id;
    private String name;

    @Relation(Relation.Kind.MANY_TO_ONE)
    private Address address;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "company")
    private List<Department> departments;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Address getAddress() { return address; }
    public void setAddress(Address address) { this.address = address; }
    public List<Department> getDepartments() { return departments; }
    public void setDepartments(List<Department> departments) { this.departments = departments; }
}

@MappedEntity("address")
class Address {
    @Id
    @GeneratedValue
    private Long id;
    private String street;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getStreet() { return street; }
    public void setStreet(String street) { this.street = street; }
}

@MappedEntity("department")
class Department {
    @Id
    @GeneratedValue
    private Long id;
    private String deptName;

    @Relation(Relation.Kind.MANY_TO_ONE)
    private Company company;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "department")
    private List<Employee> employees;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getDeptName() { return deptName; }
    public void setDeptName(String deptName) { this.deptName = deptName; }
    public Company getCompany() { return company; }
    public void setCompany(Company company) { this.company = company; }
    public List<Employee> getEmployees() { return employees; }
    public void setEmployees(List<Employee> employees) { this.employees = employees; }
}

@MappedEntity("employee")
class Employee {
    @Id
    @GeneratedValue
    private Long id;
    private String empName;

    @Relation(Relation.Kind.MANY_TO_ONE)
    private Department department;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getEmpName() { return empName; }
    public void setEmpName(String empName) { this.empName = empName; }
    public Department getDepartment() { return department; }
    public void setDepartment(Department department) { this.department = department; }
}
""")
        def query = repository.getRequiredMethod("findById", Long).stringValue(Query).get()

        expect:
        query.startsWith('SELECT json_build_object(')
        // To-one relationship address
        query.contains("'address', (SELECT json_build_object('id', address_.\"id\", 'street', address_.\"street\") FROM \"address\" address_ WHERE address_.\"id\" = company_.\"address_id\")")
        // Nested to-many departments -> employees
        query.contains("'employees', (SELECT COALESCE(json_agg(json_build_object('id', employees_.\"id\", 'empName', employees_.\"emp_name\")), json_build_array()) FROM \"employee\" employees_ WHERE employees_.\"department_id\" = departments_.\"id\")")
        query.contains("WHERE (company_.\"id\" = ?)")
    }

    void "test nested JSON follows serialization property names and ignored properties"() {
        given:
        def repository = buildRepository('test.SerializedPropertyRepository', """
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.POSTGRES)
interface SerializedPropertyRepository extends CrudRepository<SerializedPropertyEntity, Long> {
    @Join(value = "profile", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<SerializedPropertyEntity> findAll();
}

@MappedEntity("serialized_property_entity")
class SerializedPropertyEntity {
    @Id
    @GeneratedValue
    private Long id;
    @JsonProperty("display_name")
    private String name;
    @JsonIgnore
    private String internalNote;
    @Relation(Relation.Kind.ONE_TO_ONE)
    private SerializedProfile profile;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getInternalNote() { return internalNote; }
    public void setInternalNote(String internalNote) { this.internalNote = internalNote; }
    public SerializedProfile getProfile() { return profile; }
    public void setProfile(SerializedProfile profile) { this.profile = profile; }
}

@MappedEntity("serialized_profile")
class SerializedProfile {
    @Id
    @GeneratedValue
    private Long id;
    private String value;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
}
""")
        def query = getQuery(repository.getRequiredMethod("findAll"))

        expect:
        query.contains("'display_name', serialized_property_entity_.\"name\"")
        !query.contains("internal_note")
        query.contains("'profile'")
        query.contains('FROM "serialized_profile"')
    }

    void "test nested JSON supports many to many join tables"() {
        given:
        def repository = buildRepository('test.PlaylistRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.sql.JoinColumn;
import io.micronaut.data.annotation.sql.JoinTable;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PlaylistRepository extends CrudRepository<Playlist, Long> {
    @Join(value = "tracks", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<Playlist> findAll();
}

@MappedEntity("playlist")
class Playlist {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    @JoinTable(name = "playlist_track_link",
        joinColumns = @JoinColumn(name = "playlist_id"),
        inverseJoinColumns = @JoinColumn(name = "track_id"))
    @Relation(Relation.Kind.MANY_TO_MANY)
    private List<Track> tracks;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<Track> getTracks() { return tracks; }
    public void setTracks(List<Track> tracks) { this.tracks = tracks; }
}

@MappedEntity("track")
class Track {
    @Id
    @GeneratedValue
    private Long id;
    private String title;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
}
""")
        def query = getQuery(repository.getRequiredMethod("findAll"))

        expect:
        query.contains("'tracks', (SELECT COALESCE(json_agg(json_build_object(")
        query.contains('FROM "track" tracks_')
        query.contains('JOIN "playlist_track_link" tracks__jt_ ON tracks__jt_."track_id" = tracks_."id"')
        query.contains('WHERE tracks__jt_."playlist_id" = playlist_."id"')
    }

    void "test nested JSON preserves filtering ordering pagination and count semantics"() {
        given:
        def repository = buildRepository('test.PagedParentRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.POSTGRES)
interface PagedParentRepository extends CrudRepository<PagedParent, Long> {

    @Join(value = "children", alias = "c_", type = Join.Type.LEFT_FETCH)
    @Join(value = "tags", alias = "t_", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Page<PagedParent> findByNameOrderByName(String name, Pageable pageable);
}

@MappedEntity("paged_parent")
class PagedParent {
    @Id
    @GeneratedValue
    private Long id;
    private String name;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<PagedChild> children;

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<PagedTag> tags;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<PagedChild> getChildren() { return children; }
    public void setChildren(List<PagedChild> children) { this.children = children; }
    public List<PagedTag> getTags() { return tags; }
    public void setTags(List<PagedTag> tags) { this.tags = tags; }
}

@MappedEntity("paged_child")
class PagedChild {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private PagedParent parent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public PagedParent getParent() { return parent; }
    public void setParent(PagedParent parent) { this.parent = parent; }
}

@MappedEntity("paged_tag")
class PagedTag {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private PagedParent parent;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public PagedParent getParent() { return parent; }
    public void setParent(PagedParent parent) { this.parent = parent; }
}
""")
        def method = repository.getRequiredMethod("findByNameOrderByName", String, Pageable)
        def query = getQuery(method)
        def countQuery = getCountQuery(method)

        expect:
        query.startsWith('SELECT json_build_object(')
        query.contains('FROM "paged_parent" paged_parent_')
        query.contains('WHERE (paged_parent_."name" = ?)')
        !query.contains('ORDER BY')
        !query.contains('LEFT JOIN')
        countQuery.startsWith('SELECT COUNT(')
        countQuery.contains('FROM "paged_parent" paged_parent_')
        countQuery.contains('WHERE (paged_parent_."name" = ?)')
        !countQuery.contains('json_build_object')
        !countQuery.contains('LIMIT')

    }

    void "test nested JSON preserves scalar JSON values and SQL read transformers"() {
        given:
        def repository = buildRepository('test.ScalarRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.sql.ColumnTransformer;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.POSTGRES)
interface ScalarRepository extends CrudRepository<ScalarEntity, Long> {
    @QueryResult(type = QueryResult.Type.JSON)
    List<ScalarEntity> findAll();
}

@MappedEntity("scalar_entity")
class ScalarEntity {
    @Id
    @GeneratedValue
    private Long id;
    private java.math.BigDecimal amount;
    private java.time.LocalDate createdDate;
    private java.time.Instant observedAt;
    @ColumnTransformer(read = "UPPER(@.code)")
    private String code;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public java.math.BigDecimal getAmount() { return amount; }
    public void setAmount(java.math.BigDecimal amount) { this.amount = amount; }
    public java.time.LocalDate getCreatedDate() { return createdDate; }
    public void setCreatedDate(java.time.LocalDate createdDate) { this.createdDate = createdDate; }
    public java.time.Instant getObservedAt() { return observedAt; }
    public void setObservedAt(java.time.Instant observedAt) { this.observedAt = observedAt; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
}
""")
        def query = getQuery(repository.getRequiredMethod("findAll"))

        expect:
        query.contains("'id', scalar_entity_.\"id\"")
        query.contains("'amount', scalar_entity_.\"amount\"")
        query.contains("'createdDate', scalar_entity_.\"created_date\"")
        query.contains("'observedAt', scalar_entity_.\"observed_at\"")
        query.contains("'code', UPPER(scalar_entity_.code)")
    }

    void "test nested JSON diagnoses unsupported attribute converters"() {
        when:
        buildRepository('test.ConverterRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.model.runtime.convert.AttributeConverter;
import io.micronaut.core.convert.ConversionContext;

@JdbcRepository(dialect = Dialect.POSTGRES)
interface ConverterRepository extends CrudRepository<ConvertedEntity, Long> {
    @QueryResult(type = QueryResult.Type.JSON)
    List<ConvertedEntity> findAll();
}

@MappedEntity("converted_entity")
class ConvertedEntity {
    @Id
    @GeneratedValue
    private Long id;
    @MappedProperty(converter = StringConverter.class)
    private String code;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
}

class StringConverter implements AttributeConverter<String, String> {
    public String convertToPersistedValue(String value, ConversionContext context) { return value; }
    public String convertToEntityValue(String value, ConversionContext context) { return value; }
}
""")

        then:
        def exception = thrown(RuntimeException)
        exception.message.contains('does not support attribute converter')
        exception.message.contains('ConvertedEntity.code')
    }

    void "test PostgreSQL and Oracle generate equivalent selected graph shapes"() {
        given:
        def graphSource = { String repositoryName, String dialect -> """
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repositoryName} extends CrudRepository<GraphRoot, Long> {
    @Join(value = "address", type = Join.Type.LEFT_FETCH)
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<GraphRoot> findAll();
}

@MappedEntity("graph_root")
class GraphRoot {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private GraphAddress address;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "root")
    private List<GraphChild> children;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public GraphAddress getAddress() { return address; }
    public void setAddress(GraphAddress address) { this.address = address; }
    public List<GraphChild> getChildren() { return children; }
    public void setChildren(List<GraphChild> children) { this.children = children; }
}

@MappedEntity("graph_address")
class GraphAddress {
    @Id
    @GeneratedValue
    private Long id;
    private String city;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
}

@MappedEntity("graph_child")
class GraphChild {
    @Id
    @GeneratedValue
    private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private GraphRoot root;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public GraphRoot getRoot() { return root; }
    public void setRoot(GraphRoot root) { this.root = root; }
}
""" }
        def postgresRepository = buildRepository('test.PostgresGraphRepository', graphSource('PostgresGraphRepository', 'POSTGRES'))
        def oracleRepository = buildRepository('test.OracleGraphRepository', graphSource('OracleGraphRepository', 'ORACLE'))
        def postgresQuery = getQuery(postgresRepository.getRequiredMethod("findAll"))
        def oracleQuery = getQuery(oracleRepository.getRequiredMethod("findAll"))

        expect:
        postgresQuery.startsWith('SELECT json_build_object(')
        oracleQuery.startsWith('SELECT JSON_OBJECT(')
        [postgresQuery, oracleQuery].collect { it.toLowerCase() }.every {
            it.contains("'id'")
                && it.contains("'name'")
                && it.contains("'address'")
                && it.contains("'children'")
                && it.contains('from "graph_root"')
                && it.contains('from "graph_address"')
                && it.contains('from "graph_child"')
        }
        postgresQuery.toLowerCase().contains('address_')
        oracleQuery.toLowerCase().contains('address_')
        postgresQuery.toLowerCase().contains('children_')
        oracleQuery.toLowerCase().contains('children_')
    }

    void "test hand-written @Query methods with @QueryResult retain custom query"() {
        given:
        def repository = buildRepository('test.CustomJsonRepository', """
import io.micronaut.data.annotation.*;
import io.micronaut.data.model.query.builder.sql.Dialect;

@io.micronaut.data.jdbc.annotation.JdbcRepository(dialect = Dialect.POSTGRES)
interface CustomJsonRepository extends CrudRepository<SimpleEntity, Long> {

    @Override
    List<SimpleEntity> findAll();

    @Query("SELECT json_build_object('id', s.id, 'name', upper(s.name)) AS DATA FROM simple_entity s WHERE s.id = :id")
    @QueryResult(type = QueryResult.Type.JSON)
    Optional<SimpleEntity> getCustom(Long id);
}

@MappedEntity("simple_entity")
class SimpleEntity {
    @Id
    @GeneratedValue
    private Long id;
    private String name;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
""")
        def tabularQuery = repository.getRequiredMethod("findAll").stringValue(Query).get()
        def query = repository.getRequiredMethod("getCustom", Long).stringValue(Query).get()

        expect:
        !tabularQuery.contains('json_build_object')
        tabularQuery.contains('FROM "simple_entity" simple_entity_')
        query == "SELECT json_build_object('id', s.id, 'name', upper(s.name)) AS DATA FROM simple_entity s WHERE s.id = :id"
    }

    void "test nested JSON preserves INNER_FETCH existence filtering vs LEFT_FETCH in both dialects"() {
        given:
        def buildSource = { String repoName, String dialect -> """
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repoName} extends CrudRepository<FetchParent, Long> {
    @Join(value = "children", type = Join.Type.INNER_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<FetchParent> findByNameNotNull();

    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<FetchParent> findByNameIsNotNull();
}

@MappedEntity("fetch_parent")
class FetchParent {
    @Id @GeneratedValue private Long id;
    private String name;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<FetchChild> children;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<FetchChild> getChildren() { return children; }
    public void setChildren(List<FetchChild> children) { this.children = children; }
}

@MappedEntity("fetch_child")
class FetchChild {
    @Id @GeneratedValue private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private FetchParent parent;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public FetchParent getParent() { return parent; }
    public void setParent(FetchParent parent) { this.parent = parent; }
}
""" }
        def pgRepo = buildRepository('test.PgFetchRepo', buildSource('PgFetchRepo', 'POSTGRES'))
        def oraRepo = buildRepository('test.OraFetchRepo', buildSource('OraFetchRepo', 'ORACLE'))
        def pgInner = getQuery(pgRepo.getRequiredMethod("findByNameNotNull"))
        def pgLeft = getQuery(pgRepo.getRequiredMethod("findByNameIsNotNull"))
        def oraInner = getQuery(oraRepo.getRequiredMethod("findByNameNotNull"))
        def oraLeft = getQuery(oraRepo.getRequiredMethod("findByNameIsNotNull"))

        expect:
        !pgInner.contains('INNER JOIN')
        !oraInner.contains('INNER JOIN')
        pgInner.contains('WHERE (fetch_parent_."name" IS NOT NULL AND EXISTS (SELECT 1 FROM "fetch_child"')
        oraInner.contains('WHERE (fetch_parent_."NAME" IS NOT NULL AND EXISTS (SELECT 1 FROM "FETCH_CHILD"')
        !pgLeft.contains('EXISTS')
        !oraLeft.contains('EXISTS')
    }

    void "test nested JSON includes @Version, applies associated @Where, and omits non-fetch joins from JSON"() {
        given:
        def buildSource = { String repoName, String dialect -> """
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repoName} extends CrudRepository<VersionedParent, Long> {
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @Join(value = "filterOnlyTags", type = Join.Type.INNER)
    @QueryResult(type = QueryResult.Type.JSON)
    List<VersionedParent> findAll();
}

@MappedEntity("versioned_parent")
class VersionedParent {
    @Id @GeneratedValue private Long id;
    @Version private Long version;
    private String name;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<FilteredChild> children;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<FilterOnlyTag> filterOnlyTags;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<FilteredChild> getChildren() { return children; }
    public void setChildren(List<FilteredChild> children) { this.children = children; }
    public List<FilterOnlyTag> getFilterOnlyTags() { return filterOnlyTags; }
    public void setFilterOnlyTags(List<FilterOnlyTag> filterOnlyTags) { this.filterOnlyTags = filterOnlyTags; }
}

@MappedEntity("filtered_child")
@Where("@.deleted = false")
class FilteredChild {
    @Id @GeneratedValue private Long id;
    private String name;
    private boolean deleted;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private VersionedParent parent;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public VersionedParent getParent() { return parent; }
    public void setParent(VersionedParent parent) { this.parent = parent; }
}

@MappedEntity("filter_only_tag")
class FilterOnlyTag {
    @Id @GeneratedValue private Long id;
    private String tag;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private VersionedParent parent;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTag() { return tag; }
    public void setTag(String tag) { this.tag = tag; }
    public VersionedParent getParent() { return parent; }
    public void setParent(VersionedParent parent) { this.parent = parent; }
}
""" }
        def pgQuery = getQuery(buildRepository('test.PgVersionRepo', buildSource('PgVersionRepo', 'POSTGRES')).getRequiredMethod("findAll"))
        def oraQuery = getQuery(buildRepository('test.OraVersionRepo', buildSource('OraVersionRepo', 'ORACLE')).getRequiredMethod("findAll"))

        expect:
        pgQuery.contains("'version', versioned_parent_.\"version\"")
        oraQuery.contains("'version' VALUE versioned_parent_.\"VERSION\"")
        pgQuery.contains("(children_.deleted = false)")
        oraQuery.contains("(children_.deleted = false)")
        pgQuery.contains('INNER JOIN "filter_only_tag"')
        oraQuery.contains('INNER JOIN "FILTER_ONLY_TAG"')
        !pgQuery.contains("'filterOnlyTags'")
        !oraQuery.contains("'filterOnlyTags'")
    }

    void "test nested JSON preserves root-ID pagination and distinctness with non-fetch to-many joins"() {
        given:
        def buildSource = { String repoName, String dialect -> """
import io.micronaut.data.annotation.*;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repoName} extends CrudRepository<OuterJoinParent, Long> {
    @Join(value = "tags", type = Join.Type.INNER)
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Page<OuterJoinParent> findByTagsLabel(String label, Pageable pageable);

    @Join(value = "tags", type = Join.Type.INNER)
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<OuterJoinParent> findDistinctByTagsLabel(String label);
}

@MappedEntity("oj_parent")
class OuterJoinParent {
    @Id @GeneratedValue private Long id;
    private String name;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<OuterJoinChild> children;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<OuterJoinTag> tags;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<OuterJoinChild> getChildren() { return children; }
    public void setChildren(List<OuterJoinChild> children) { this.children = children; }
    public List<OuterJoinTag> getTags() { return tags; }
    public void setTags(List<OuterJoinTag> tags) { this.tags = tags; }
}

@MappedEntity("oj_child")
class OuterJoinChild {
    @Id @GeneratedValue private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private OuterJoinParent parent;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public OuterJoinParent getParent() { return parent; }
    public void setParent(OuterJoinParent parent) { this.parent = parent; }
}

@MappedEntity("oj_tag")
class OuterJoinTag {
    @Id @GeneratedValue private Long id;
    private String label;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private OuterJoinParent parent;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public OuterJoinParent getParent() { return parent; }
    public void setParent(OuterJoinParent parent) { this.parent = parent; }
}
""" }
        def pgRepo = buildRepository('test.PgOuterJoinRepo', buildSource('PgOuterJoinRepo', 'POSTGRES'))
        def oraRepo = buildRepository('test.OraOuterJoinRepo', buildSource('OraOuterJoinRepo', 'ORACLE'))
        def pgPaged = getQuery(pgRepo.getRequiredMethod("findByTagsLabel", String, Pageable))
        def oraPaged = getQuery(oraRepo.getRequiredMethod("findByTagsLabel", String, Pageable))
        def pgDistinct = getQuery(pgRepo.getRequiredMethod("findDistinctByTagsLabel", String))
        def oraDistinct = getQuery(oraRepo.getRequiredMethod("findDistinctByTagsLabel", String))

        expect:
        pgPaged.contains('WHERE (outer_join_parent_."id" IN (SELECT ')
        oraPaged.contains('WHERE (outer_join_parent_."ID" IN (SELECT ')
        !pgPaged.contains('FROM "oj_parent" outer_join_parent_ INNER JOIN "oj_tag"')
        !oraPaged.contains('FROM "OJ_PARENT" outer_join_parent_ INNER JOIN "OJ_TAG"')
        !pgDistinct.startsWith('SELECT DISTINCT')
        !oraDistinct.startsWith('SELECT DISTINCT')
        pgDistinct.contains('WHERE EXISTS (SELECT 1 FROM "oj_parent" distinct_outer_join_parent_ INNER JOIN "oj_tag"')
        oraDistinct.contains('WHERE EXISTS (SELECT 1 FROM "OJ_PARENT" distinct_outer_join_parent_ INNER JOIN "OJ_TAG"')
    }

    void "test 3-level nested paths, unidirectional OneToMany, bidirectional ManyToMany, composite keys, OrderBy, recursive Embedded, and >50 fields"() {
        given:
        def wideFields = (1..52).collect { "private String col${it};" }.join("\n    ")
        def wideAccessors = (1..52).collect { "public String getCol${it}() { return col${it}; }\n    public void setCol${it}(String v) { this.col${it} = v; }" }.join("\n    ")
        def graphSource = { String repoName, String dialect -> """
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.sql.JoinColumn;
import io.micronaut.data.annotation.sql.JoinTable;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repoName} extends CrudRepository<DeepCompany, Long> {
    @Join(value = "departments", type = Join.Type.LEFT_FETCH)
    @Join(value = "departments.employees", type = Join.Type.LEFT_FETCH)
    @Join(value = "departments.employees.manager", type = Join.Type.LEFT_FETCH)
    @Join(value = "unidirNotes", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<DeepCompany> findAll();
}

@MappedEntity("deep_company")
class DeepCompany {
    @Id @GeneratedValue private Long id;
    @Relation(Relation.Kind.EMBEDDED) private DeepAddress address;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "company")
    private List<DeepDepartment> departments;
    @Relation(Relation.Kind.ONE_TO_MANY)
    private List<UnidirNote> unidirNotes;
    ${wideFields}
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public DeepAddress getAddress() { return address; }
    public void setAddress(DeepAddress address) { this.address = address; }
    public List<DeepDepartment> getDepartments() { return departments; }
    public void setDepartments(List<DeepDepartment> departments) { this.departments = departments; }
    public List<UnidirNote> getUnidirNotes() { return unidirNotes; }
    public void setUnidirNotes(List<UnidirNote> unidirNotes) { this.unidirNotes = unidirNotes; }
    ${wideAccessors}
}

@Embeddable
class DeepAddress {
    private String city;
    @Relation(Relation.Kind.EMBEDDED) private DeepCoordinates coordinates;
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
    public DeepCoordinates getCoordinates() { return coordinates; }
    public void setCoordinates(DeepCoordinates coordinates) { this.coordinates = coordinates; }
}

@Embeddable
class DeepCoordinates {
    private Double lat;
    @MappedProperty("lon_deg")
    private Double lon;
    public Double getLat() { return lat; }
    public void setLat(Double lat) { this.lat = lat; }
    public Double getLon() { return lon; }
    public void setLon(Double lon) { this.lon = lon; }
}

@MappedEntity("deep_department")
class DeepDepartment {
    @Id @GeneratedValue private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private DeepCompany company;
    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "department")
    private List<DeepEmployee> employees;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public DeepCompany getCompany() { return company; }
    public void setCompany(DeepCompany company) { this.company = company; }
    @OrderBy(value = "sortRank", descending = true)
    public List<DeepEmployee> getEmployees() { return employees; }
    public void setEmployees(List<DeepEmployee> employees) { this.employees = employees; }
}

@MappedEntity("deep_employee")
class DeepEmployee {
    @Id @GeneratedValue private Long id;
    @MappedProperty("sort_rank")
    private int sortRank;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private DeepDepartment department;
    @Relation(Relation.Kind.MANY_TO_ONE)
    private DeepManager manager;
    ${wideFields}
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public int getSortRank() { return sortRank; }
    public void setSortRank(int sortRank) { this.sortRank = sortRank; }
    public DeepDepartment getDepartment() { return department; }
    public void setDepartment(DeepDepartment department) { this.department = department; }
    public DeepManager getManager() { return manager; }
    public void setManager(DeepManager manager) { this.manager = manager; }
    ${wideAccessors}
}

@MappedEntity("deep_manager")
class DeepManager {
    @Id @GeneratedValue private Long id;
    private String code;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
}

@MappedEntity("unidir_note")
class UnidirNote {
    @Id @GeneratedValue private Long id;
    private String body;
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
}
""" }
        def m2mSource = { String repoName, String dialect -> """
import io.micronaut.data.annotation.*;
import io.micronaut.data.annotation.sql.JoinColumn;
import io.micronaut.data.annotation.sql.JoinTable;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repoName} extends CrudRepository<CompCourse, CompKey> {
    @Join(value = "students", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<CompCourse> findAll();
}

@JdbcRepository(dialect = Dialect.${dialect})
interface ${repoName}Inverse extends CrudRepository<CompStudent, CompKey> {
    @Join(value = "courses", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<CompStudent> findAll();
}

@Embeddable
class CompKey {
    @MappedProperty("tenant_id")
    private Long tenantId;
    @MappedProperty("item_code")
    private String itemCode;
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getItemCode() { return itemCode; }
    public void setItemCode(String itemCode) { this.itemCode = itemCode; }
}

@MappedEntity("comp_course")
class CompCourse {
    @EmbeddedId private CompKey id;
    private String title;
    @JoinTable(name = "course_enrollment",
        joinColumns = {@JoinColumn(name = "course_tenant_id"), @JoinColumn(name = "course_code")},
        inverseJoinColumns = {@JoinColumn(name = "student_tenant_id"), @JoinColumn(name = "student_code")})
    @Relation(Relation.Kind.MANY_TO_MANY)
    private List<CompStudent> students;
    public CompKey getId() { return id; }
    public void setId(CompKey id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public List<CompStudent> getStudents() { return students; }
    public void setStudents(List<CompStudent> students) { this.students = students; }
}

@MappedEntity("comp_student")
class CompStudent {
    @EmbeddedId private CompKey id;
    private String fullName;
    @Relation(value = Relation.Kind.MANY_TO_MANY, mappedBy = "students")
    private List<CompCourse> courses;
    public CompKey getId() { return id; }
    public void setId(CompKey id) { this.id = id; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public List<CompCourse> getCourses() { return courses; }
    public void setCourses(List<CompCourse> courses) { this.courses = courses; }
}
""" }
        def pgDeep = getQuery(buildRepository('test.PgDeepRepo', graphSource('PgDeepRepo', 'POSTGRES')).getRequiredMethod("findAll"))
        def oraDeep = getQuery(buildRepository('test.OraDeepRepo', graphSource('OraDeepRepo', 'ORACLE')).getRequiredMethod("findAll"))
        def pgOwner = getQuery(buildRepository('test.PgCompRepo', m2mSource('PgCompRepo', 'POSTGRES')).getRequiredMethod("findAll"))
        def pgInv = getQuery(buildRepository('test.PgCompRepo2Inverse', m2mSource('PgCompRepo2', 'POSTGRES')).getRequiredMethod("findAll"))
        def oraInv = getQuery(buildRepository('test.OraCompRepoInverse', m2mSource('OraCompRepo', 'ORACLE')).getRequiredMethod("findAll"))

        expect:
        // 3rd level nesting present in both dialects
        pgDeep.contains("'manager', (SELECT json_build_object(")
        oraDeep.contains("'manager' VALUE (SELECT JSON_OBJECT(")
        // Recursive @Embedded leaves mapped properly
        pgDeep.contains("'coordinates', json_build_object('lat', deep_company_.\"lat\", 'lon', deep_company_.\"lon_deg\")")
        oraDeep.contains("'coordinates' VALUE JSON_OBJECT('lat' VALUE deep_company_.\"LAT\", 'lon' VALUE deep_company_.\"LON_DEG\" RETURNING JSON)")
        // @OrderBy resolves persisted column + descending direction
        pgDeep.contains('ORDER BY employees_."sort_rank" DESC')
        oraDeep.contains('ORDER BY employees_."SORT_RANK" DESC')
        // Unidirectional @OneToMany without mappedBy uses implicit join table
        pgDeep.contains('JOIN "deep_company_unidir_note"')
        oraDeep.contains('JOIN "DEEP_COMPANY_UNIDIR_NOTE"')
        // PostgreSQL chunks wide objects (>50 pairs) via jsonb concatenation
        pgDeep.startsWith('SELECT (jsonb_build_object(')
        pgDeep.contains(') || jsonb_build_object(')
        pgDeep.contains('))::json')
        pgDeep.contains("'employees', (SELECT COALESCE(json_agg((jsonb_build_object(")
        // Bidirectional @ManyToMany with composite keys correlates both column pairs in both directions
        pgOwner.contains('JOIN "course_enrollment" students__jt_ ON students__jt_."student_tenant_id" = students_."tenant_id" AND students__jt_."student_code" = students_."item_code"')
        pgOwner.contains('WHERE students__jt_."course_tenant_id" = comp_course_."tenant_id" AND students__jt_."course_code" = comp_course_."item_code"')
        pgInv.contains('JOIN "course_enrollment" courses__jt_ ON courses__jt_."course_tenant_id" = courses_."tenant_id" AND courses__jt_."course_code" = courses_."item_code"')
        pgInv.contains('WHERE courses__jt_."student_tenant_id" = comp_student_."tenant_id" AND courses__jt_."student_code" = comp_student_."item_code"')
        oraInv.contains('JOIN "COURSE_ENROLLMENT" courses__jt_ ON courses__jt_."COURSE_TENANT_ID" = courses_."TENANT_ID" AND courses__jt_."COURSE_CODE" = courses_."ITEM_CODE"')
        oraInv.contains('WHERE courses__jt_."STUDENT_TENANT_ID" = comp_student_."TENANT_ID" AND courses__jt_."STUDENT_CODE" = comp_student_."ITEM_CODE"')
    }
}
