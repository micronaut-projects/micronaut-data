package io.micronaut.data.search.elasticsearch;

import io.micronaut.data.repository.CrudRepository;
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository;

/**
 * Blocking repository for {@link VersionedBook}.
 */
@ElasticsearchRepository
public interface VersionedBookRepository extends CrudRepository<VersionedBook, String> {
}
