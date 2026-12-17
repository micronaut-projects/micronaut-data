package io.micronaut.data.search.opensearch

import groovy.transform.Memoized
import io.micronaut.data.search.tck.AbstractReactiveHybridSearchSpec
import io.micronaut.data.search.tck.repositories.ArticleHybridSearchRepository
import io.micronaut.data.search.tck.repositories.AsyncArticleHybridSearchRepository
import io.micronaut.data.search.tck.repositories.ReactorArticleHybridSearchRepository
import io.micronaut.test.support.TestPropertyProvider

class OpenSearchHybridSearchSpec extends AbstractReactiveHybridSearchSpec implements TestPropertyProvider {

    @Override
    Map<String, String> getProperties() {
        return OpenSearchTestContainer.properties()
    }

    @Memoized
    @Override
    ArticleHybridSearchRepository getArticleRepository() {
        return context.getBean(OpenSearchArticleHybridSearchRepository)
    }

    @Memoized
    @Override
    ReactorArticleHybridSearchRepository getReactiveArticleRepository() {
        return context.getBean(OpenSearchReactorArticleHybridSearchRepository)
    }

    @Memoized
    @Override
    AsyncArticleHybridSearchRepository getAsyncArticleRepository() {
        return context.getBean(OpenSearchAsyncArticleHybridSearchRepository)
    }
}
