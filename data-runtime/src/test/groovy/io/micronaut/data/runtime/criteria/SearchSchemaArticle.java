package io.micronaut.data.runtime.criteria;

import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.search.SearchField;
import io.micronaut.data.annotation.search.Searchable;

/**
 * A searchable entity in a declared schema, whose Oracle Text policy is qualified with that schema.
 */
@MappedEntity(value = "schema_article", schema = "APP")
@Searchable
public class SearchSchemaArticle {

    @Id
    @GeneratedValue
    private Long id;
    @SearchField
    private String title;
    @SearchField
    private String body;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }
}
