package io.micronaut.data.document.mongodb.search;

import io.micronaut.data.mongodb.annotation.MongoRepository;
import io.micronaut.data.repository.async.AsyncSearchRepository;

import java.util.UUID;

@MongoRepository
public interface MongoAtlasAsyncArticleHybridSearchRepository extends AsyncSearchRepository<AtlasArticle, UUID> {
}
