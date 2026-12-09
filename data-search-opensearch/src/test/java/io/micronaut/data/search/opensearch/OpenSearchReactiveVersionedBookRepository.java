package io.micronaut.data.search.opensearch;

import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import io.micronaut.data.search.opensearch.annotation.OpenSearchRepository;

/**
 * Reactive repository for {@link VersionedBook}.
 */
@OpenSearchRepository
public interface OpenSearchReactiveVersionedBookRepository extends ReactorCrudRepository<VersionedBook, String> {
}
