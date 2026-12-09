package io.micronaut.data.search.opensearch;

import io.micronaut.data.repository.CrudRepository;
import io.micronaut.data.search.opensearch.annotation.OpenSearchRepository;

/**
 * Blocking repository for {@link VersionedBook}.
 */
@OpenSearchRepository
public interface OpenSearchVersionedBookRepository extends CrudRepository<VersionedBook, String> {
}
