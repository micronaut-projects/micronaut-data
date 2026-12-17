package io.micronaut.data.search.elasticsearch;

import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository;

/**
 * Reactive repository for {@link VersionedBook}.
 */
@ElasticsearchRepository
public interface ReactiveVersionedBookRepository extends ReactorCrudRepository<VersionedBook, String> {
}
