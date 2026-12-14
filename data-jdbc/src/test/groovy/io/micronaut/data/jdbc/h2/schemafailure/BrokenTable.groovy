package io.micronaut.data.jdbc.h2.schemafailure

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.MappedProperty

/**
 * An entity whose table cannot be created: its column definition is not a type.
 */
@MappedEntity("broken_table")
class BrokenTable {
    @Id
    @GeneratedValue
    Long id

    @MappedProperty(definition = "NOT_A_TYPE(")
    String name
}
