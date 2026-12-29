package io.micronaut.data.jdbc.postgres.nestedjson

import io.micronaut.context.ApplicationContext
import io.micronaut.data.annotation.Join
import io.micronaut.data.annotation.Query
import io.micronaut.data.annotation.QueryResult
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.jdbc.nestedjson.NestedJsonAddress
import io.micronaut.data.jdbc.nestedjson.NestedJsonChild
import io.micronaut.data.jdbc.nestedjson.NestedJsonCourse
import io.micronaut.data.jdbc.nestedjson.NestedJsonLead
import io.micronaut.data.jdbc.nestedjson.NestedJsonParent
import io.micronaut.data.jdbc.nestedjson.NestedJsonSoftItem
import io.micronaut.data.jdbc.nestedjson.NestedJsonSoftParent
import io.micronaut.data.jdbc.nestedjson.NestedJsonStudent
import io.micronaut.data.jdbc.nestedjson.NestedJsonTag
import io.micronaut.data.jdbc.postgres.PostgresTestPropertyProvider
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

class PostgresNestedJsonQuerySpec extends Specification implements PostgresTestPropertyProvider {

    @Shared
    @AutoCleanup
    ApplicationContext applicationContext = ApplicationContext.run(getProperties())

    @Shared
    NestedJsonParentRepository parentRepository = applicationContext.getBean(NestedJsonParentRepository)

    @Shared
    NestedJsonAddressRepository addressRepository = applicationContext.getBean(NestedJsonAddressRepository)

    @Shared
    NestedJsonChildRepository childRepository = applicationContext.getBean(NestedJsonChildRepository)

    @Shared
    NestedJsonLeadRepository leadRepository = applicationContext.getBean(NestedJsonLeadRepository)

    @Shared
    NestedJsonTagRepository tagRepository = applicationContext.getBean(NestedJsonTagRepository)

    @Shared
    NestedJsonSoftParentRepository softParentRepository = applicationContext.getBean(NestedJsonSoftParentRepository)

    @Shared
    NestedJsonSoftItemRepository softItemRepository = applicationContext.getBean(NestedJsonSoftItemRepository)

    @Shared
    NestedJsonCourseRepository courseRepository = applicationContext.getBean(NestedJsonCourseRepository)

    @Shared
    NestedJsonStudentRepository studentRepository = applicationContext.getBean(NestedJsonStudentRepository)

    @Override
    List<String> packages() {
        ["io.micronaut.data.jdbc.postgres.nestedjson", "io.micronaut.data.jdbc.nestedjson"]
    }

    void "generated PostgreSQL JSON query executes and preserves independent collections"() {
        given:
        cleanupData()
        def address = addressRepository.save(new NestedJsonAddress(city: "Berlin"))
        def parent = new NestedJsonParent(name: "populated", address: address)
        parent.children = [
            new NestedJsonChild(name: "child-a", parent: parent),
            new NestedJsonChild(name: null, parent: parent)
        ]
        parent.tags = [
            new NestedJsonTag(name: "tag-a", parent: parent),
            new NestedJsonTag(name: "tag-b", parent: parent)
        ]
        parentRepository.save(parent)

        when:
        def result = parentRepository.findAll().find { it.name == "populated" }

        then:
        result != null
        result.postLoadCount == 1
        result.address.city == "Berlin"
        result.children*.name as Set == ["child-a", null] as Set
        result.tags*.name as Set == ["tag-a", "tag-b"] as Set
        result.children.size() == 2
        result.tags.size() == 2

        cleanup:
        cleanupData()
    }

    void "generated PostgreSQL JSON query maps null relationships and empty collections"() {
        given:
        cleanupData()
        parentRepository.save(new NestedJsonParent(name: "empty"))

        when:
        def result = parentRepository.findAll().find { it.name == "empty" }

        then:
        result != null
        result.postLoadCount == 1
        result.address == null
        result.children != null
        result.children.empty
        result.tags != null
        result.tags.empty

        cleanup:
        cleanupData()
    }

    void "generated PostgreSQL JSON query supports large documents"() {
        given:
        cleanupData()
        def parent = new NestedJsonParent(name: "large")
        parent.children = (1..150).collect {
            new NestedJsonChild(name: "child-${it}-" + ("x" * 50), parent: parent)
        }
        parentRepository.save(parent)

        when:
        def result = parentRepository.findById(parent.id).get()

        then:
        result.children.size() == 150
        result.children.every { it.name.startsWith("child-") }

        cleanup:
        cleanupData()
    }

    void "PostgreSQL preserves INNER_FETCH vs LEFT_FETCH, @Version updates, distinctness, pagination, and plain INNER joins"() {
        given:
        cleanupData()
        def withChild = new NestedJsonParent(name: "with-child")
        withChild.children = [new NestedJsonChild(name: "only-child", parent: withChild)]
        withChild.tags = [new NestedJsonTag(name: "match", parent: withChild), new NestedJsonTag(name: "match", parent: withChild)]
        withChild = parentRepository.save(withChild)
        withChild.name = "with-child-v1"
        withChild = parentRepository.update(withChild)

        def withoutChild = new NestedJsonParent(name: "without-child")
        withoutChild.tags = [new NestedJsonTag(name: "match", parent: withoutChild)]
        parentRepository.save(withoutChild)

        when:
        def leftResults = parentRepository.findAll()
        def innerResults = parentRepository.findByNameIsNotNull()
        def fetchedV1 = parentRepository.findById(withChild.id).get()
        fetchedV1.name = "with-child-v2"
        def updatedV2 = parentRepository.update(fetchedV1)
        def filteredOnly = parentRepository.findByTagsName("match")
        def distinctParents = parentRepository.findDistinctByTagsName("match")
        Page<NestedJsonParent> pagedParents = parentRepository.findByTagsNameOrderByName("match", Pageable.from(0, 2))

        then:
        leftResults.size() == 2
        leftResults.find { it.name == "without-child" }.children.empty
        innerResults*.name == ["with-child-v1"]
        fetchedV1.version == 1L
        updatedV2.version == 2L
        filteredOnly.every { it.children.empty }
        distinctParents*.name as Set == ["with-child-v2", "without-child"] as Set
        distinctParents.size() == 2
        pagedParents.content*.name == ["with-child-v2", "without-child"]
        pagedParents.totalSize == 2

        cleanup:
        cleanupData()
    }

    void "PostgreSQL preserves 3-level paths, descending @OrderBy, associated @Where, and bidirectional @ManyToMany"() {
        given:
        cleanupData()
        def lead1 = leadRepository.save(new NestedJsonLead(code: "L1"))
        def lead2 = leadRepository.save(new NestedJsonLead(code: "L2"))
        def parent = new NestedJsonParent(name: "deep-parent")
        parent.children = [
            new NestedJsonChild(name: "low", sortRank: 1, parent: parent, lead: lead1),
            new NestedJsonChild(name: "high", sortRank: 10, parent: parent, lead: lead2)
        ]
        parent = parentRepository.save(parent)

        def softParent = softParentRepository.save(new NestedJsonSoftParent(name: "soft-parent"))
        softItemRepository.save(new NestedJsonSoftItem(name: "active", deleted: false, parent: softParent))
        softItemRepository.save(new NestedJsonSoftItem(name: "gone", deleted: true, parent: softParent))

        def student = studentRepository.save(new NestedJsonStudent(fullName: "Ada"))
        def course = new NestedJsonCourse(title: "Databases", students: [student])
        course = courseRepository.save(course)

        when:
        def deep = parentRepository.findByIdEquals(parent.id).get()
        def soft = softParentRepository.findAll().find { it.id == softParent.id }
        def fetchedCourse = courseRepository.findById(course.id).get()
        def fetchedStudent = studentRepository.findById(student.id).get()

        then:
        deep.orderedChildren*.name == ["high", "low"]
        deep.orderedChildren*.lead*.code == ["L2", "L1"]
        soft.items*.name == ["active"]
        fetchedCourse.students*.fullName == ["Ada"]
        fetchedStudent.courses*.title == ["Databases"]

        cleanup:
        cleanupData()
    }

    private void cleanupData() {
        courseRepository.purgeEnrollments()
        courseRepository.deleteAll()
        studentRepository.deleteAll()
        softItemRepository.purgeAll()
        softParentRepository.deleteAll()
        childRepository.deleteAll()
        leadRepository.deleteAll()
        tagRepository.deleteAll()
        parentRepository.deleteAll()
        addressRepository.deleteAll()
    }
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonParentRepository extends CrudRepository<NestedJsonParent, Long> {

    @Override
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @Join(value = "tags", type = Join.Type.LEFT_FETCH)
    @Join(value = "address", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<NestedJsonParent> findAll()

    @Override
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @Join(value = "tags", type = Join.Type.LEFT_FETCH)
    @Join(value = "address", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Optional<NestedJsonParent> findById(Long id)

    @Join(value = "children", type = Join.Type.INNER_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<NestedJsonParent> findByNameIsNotNull()

    @Join(value = "tags", type = Join.Type.INNER)
    @QueryResult(type = QueryResult.Type.JSON)
    List<NestedJsonParent> findByTagsName(String tagsName)

    @Join(value = "tags", type = Join.Type.INNER)
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<NestedJsonParent> findDistinctByTagsName(String tagsName)

    @Join(value = "tags", type = Join.Type.INNER)
    @Join(value = "children", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Page<NestedJsonParent> findByTagsNameOrderByName(String tagsName, Pageable pageable)

    @Join(value = "orderedChildren", type = Join.Type.LEFT_FETCH)
    @Join(value = "orderedChildren.lead", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Optional<NestedJsonParent> findByIdEquals(Long id)
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonAddressRepository extends CrudRepository<NestedJsonAddress, Long> {
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonChildRepository extends CrudRepository<NestedJsonChild, Long> {
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonLeadRepository extends CrudRepository<NestedJsonLead, Long> {
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonTagRepository extends CrudRepository<NestedJsonTag, Long> {
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonSoftParentRepository extends CrudRepository<NestedJsonSoftParent, Long> {
    @Override
    @Join(value = "items", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    List<NestedJsonSoftParent> findAll()
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonSoftItemRepository extends CrudRepository<NestedJsonSoftItem, Long> {
    @Query("DELETE FROM nested_json_soft_item")
    void purgeAll()
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonCourseRepository extends CrudRepository<NestedJsonCourse, Long> {
    @Override
    @Join(value = "students", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Optional<NestedJsonCourse> findById(Long id)

    @Query("DELETE FROM nested_json_enrollment")
    void purgeEnrollments()
}

@JdbcRepository(dialect = Dialect.POSTGRES)
interface NestedJsonStudentRepository extends CrudRepository<NestedJsonStudent, Long> {
    @Override
    @Join(value = "courses", type = Join.Type.LEFT_FETCH)
    @QueryResult(type = QueryResult.Type.JSON)
    Optional<NestedJsonStudent> findById(Long id)
}

