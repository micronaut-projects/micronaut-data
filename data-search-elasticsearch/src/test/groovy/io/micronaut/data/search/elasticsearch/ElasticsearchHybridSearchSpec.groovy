package io.micronaut.data.search.elasticsearch

import groovy.transform.Memoized
import io.micronaut.data.search.tck.AbstractReactiveHybridSearchSpec
import io.micronaut.data.search.tck.repositories.ArticleHybridSearchRepository
import io.micronaut.data.search.tck.repositories.AsyncArticleHybridSearchRepository
import io.micronaut.data.search.tck.repositories.ReactorArticleHybridSearchRepository
import io.micronaut.test.support.TestPropertyProvider

class ElasticsearchHybridSearchSpec extends AbstractReactiveHybridSearchSpec implements TestPropertyProvider {

    @Override
    Map<String, String> getProperties() {
        return ElasticsearchTestContainer.properties()
    }

    @Memoized
    @Override
    ArticleHybridSearchRepository getArticleRepository() {
        return context.getBean(ElasticsearchArticleHybridSearchRepository)
    }

    @Memoized
    @Override
    ReactorArticleHybridSearchRepository getReactiveArticleRepository() {
        return context.getBean(ElasticsearchReactorArticleHybridSearchRepository)
    }

    @Memoized
    @Override
    AsyncArticleHybridSearchRepository getAsyncArticleRepository() {
        return context.getBean(ElasticsearchAsyncArticleHybridSearchRepository)
    }
}
