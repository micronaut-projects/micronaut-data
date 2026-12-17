package io.micronaut.data.search.elasticsearch;

import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository;
import io.micronaut.data.search.tck.repositories.AsyncArticleHybridSearchRepository;

@ElasticsearchRepository
public interface ElasticsearchAsyncArticleHybridSearchRepository extends AsyncArticleHybridSearchRepository {
}
