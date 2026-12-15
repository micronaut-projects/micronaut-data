package io.micronaut.data.runtime.config;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

/**
 * An entity whose table has the name of the join table of {@link DevSchemaShelfWithAuthors}.
 */
@MappedEntity("shelf_author")
public class DevSchemaShelfAuthorWithRank {
    @Id
    private Long id;
    private String note;
    private int rank;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public int getRank() {
        return rank;
    }

    public void setRank(int rank) {
        this.rank = rank;
    }
}
