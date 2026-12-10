package io.micronaut.data.runtime.criteria;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;
import io.micronaut.data.model.vector.FloatVector;
import jakarta.persistence.Column;

/**
 * A searchable entity identified by two properties, as an {@code @IdClass} entity is mapped.
 */
@MappedEntity("composite_article")
@Searchable
public class SearchCompositeArticle {

    @Id
    private Long id1;
    @Id
    private Long id2;
    @SearchField
    private String title;
    @Column(length = 3)
    private FloatVector embedding;

    public SearchCompositeArticle() {
    }

    public SearchCompositeArticle(Long id1, Long id2, String title) {
        this.id1 = id1;
        this.id2 = id2;
        this.title = title;
    }

    public Long getId1() {
        return id1;
    }

    public void setId1(Long id1) {
        this.id1 = id1;
    }

    public Long getId2() {
        return id2;
    }

    public void setId2(Long id2) {
        this.id2 = id2;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public FloatVector getEmbedding() {
        return embedding;
    }

    public void setEmbedding(FloatVector embedding) {
        this.embedding = embedding;
    }
}
