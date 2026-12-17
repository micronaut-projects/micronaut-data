package io.micronaut.data.runtime.config;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.sql.JoinTable;

import java.util.List;

/**
 * The shelf of {@link DevSchemaShelf} with a many-to-many association, whose join table is a new table.
 */
@MappedEntity("shelf")
public class DevSchemaShelfWithAuthors {
    @Id
    private Long id;
    private String name;
    @Relation(Relation.Kind.MANY_TO_MANY)
    @JoinTable(name = "shelf_author")
    private List<DevSchemaAuthor> authors;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public List<DevSchemaAuthor> getAuthors() {
        return authors;
    }

    public void setAuthors(List<DevSchemaAuthor> authors) {
        this.authors = authors;
    }
}
