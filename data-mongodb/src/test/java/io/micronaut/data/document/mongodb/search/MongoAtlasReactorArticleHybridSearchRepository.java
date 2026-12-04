package io.micronaut.data.document.mongodb.search;

import io.micronaut.data.mongodb.annotation.MongoRepository;
import io.micronaut.data.repository.reactive.ReactorSearchRepository;

import java.util.UUID;

@MongoRepository
public interface MongoAtlasReactorArticleHybridSearchRepository extends ReactorSearchRepository<AtlasArticle, UUID> {
}
