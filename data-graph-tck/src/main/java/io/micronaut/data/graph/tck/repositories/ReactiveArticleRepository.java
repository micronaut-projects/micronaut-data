package io.micronaut.data.graph.tck.repositories;

import io.micronaut.data.graph.tck.entities.Article;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;

public interface ReactiveArticleRepository extends ReactorCrudRepository<Article, String> {
}
