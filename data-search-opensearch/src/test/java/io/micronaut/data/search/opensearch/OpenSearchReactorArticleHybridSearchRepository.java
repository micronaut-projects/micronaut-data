package io.micronaut.data.search.opensearch;

import io.micronaut.data.search.opensearch.annotation.OpenSearchRepository;
import io.micronaut.data.search.tck.repositories.ReactorArticleHybridSearchRepository;

@OpenSearchRepository
public interface OpenSearchReactorArticleHybridSearchRepository extends ReactorArticleHybridSearchRepository {
}
