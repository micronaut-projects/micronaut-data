package io.micronaut.data.jdbc.nestedjson

import io.micronaut.core.annotation.Introspected
import io.micronaut.core.annotation.Nullable
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.MappedProperty
import io.micronaut.data.annotation.OrderBy
import io.micronaut.data.annotation.Relation
import io.micronaut.data.annotation.Version
import io.micronaut.data.annotation.Where
import io.micronaut.data.annotation.sql.JoinColumn
import io.micronaut.data.annotation.sql.JoinTable
import jakarta.persistence.PostLoad
import jakarta.persistence.Transient

@Introspected
@MappedEntity("nested_json_parent")
class NestedJsonParent {
    @Id
    @GeneratedValue
    Long id

    @Version
    Long version

    String name

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent", cascade = Relation.Cascade.ALL)
    List<NestedJsonChild> children = []

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent", cascade = Relation.Cascade.ALL)
    List<NestedJsonTag> tags = []

    @Relation(Relation.Kind.MANY_TO_ONE)
    @Nullable
    NestedJsonAddress address

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent")
    private List<NestedJsonChild> orderedChildren = []

    @OrderBy(value = "sortRank", descending = true)
    List<NestedJsonChild> getOrderedChildren() {
        orderedChildren
    }

    void setOrderedChildren(List<NestedJsonChild> orderedChildren) {
        this.orderedChildren = orderedChildren
    }

    @Transient
    int postLoadCount

    @PostLoad
    void onPostLoad() {
        postLoadCount++
    }
}

@Introspected
@MappedEntity("nested_json_child")
class NestedJsonChild {
    @Id
    @GeneratedValue
    Long id

    @Nullable
    String name

    @MappedProperty("sort_rank")
    int sortRank

    @Relation(Relation.Kind.MANY_TO_ONE)
    NestedJsonParent parent

    @Relation(Relation.Kind.MANY_TO_ONE)
    @Nullable
    NestedJsonLead lead
}

@Introspected
@MappedEntity("nested_json_lead")
class NestedJsonLead {
    @Id
    @GeneratedValue
    Long id

    String code
}

@Introspected
@MappedEntity("nested_json_tag")
class NestedJsonTag {
    @Id
    @GeneratedValue
    Long id

    String name

    @Relation(Relation.Kind.MANY_TO_ONE)
    NestedJsonParent parent
}

@Introspected
@MappedEntity("nested_json_address")
class NestedJsonAddress {
    @Id
    @GeneratedValue
    Long id

    String city
}

@Introspected
@MappedEntity("nested_json_soft_parent")
class NestedJsonSoftParent {
    @Id
    @GeneratedValue
    Long id

    String name

    @Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "parent", cascade = Relation.Cascade.ALL)
    List<NestedJsonSoftItem> items = []
}

@Introspected
@MappedEntity("nested_json_soft_item")
@Where("@.deleted = false")
class NestedJsonSoftItem {
    @Id
    @GeneratedValue
    Long id

    String name

    boolean deleted

    @Relation(Relation.Kind.MANY_TO_ONE)
    NestedJsonSoftParent parent
}

@Introspected
@MappedEntity("nested_json_course")
class NestedJsonCourse {
    @Id
    @GeneratedValue
    Long id

    String title

    @JoinTable(
        name = "nested_json_enrollment",
        joinColumns = @JoinColumn(name = "course_id"),
        inverseJoinColumns = @JoinColumn(name = "student_id")
    )
    @Relation(Relation.Kind.MANY_TO_MANY)
    List<NestedJsonStudent> students = []
}

@Introspected
@MappedEntity("nested_json_student")
class NestedJsonStudent {
    @Id
    @GeneratedValue
    Long id

    String fullName

    @Relation(value = Relation.Kind.MANY_TO_MANY, mappedBy = "students")
    List<NestedJsonCourse> courses = []
}
