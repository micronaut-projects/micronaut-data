package io.micronaut.data.search.elasticsearch;

import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository;
import io.micronaut.data.search.tck.repositories.ReactorArticleHybridSearchRepository;

@ElasticsearchRepository
public interface ElasticsearchReactorArticleHybridSearchRepository extends ReactorArticleHybridSearchRepository {
}
