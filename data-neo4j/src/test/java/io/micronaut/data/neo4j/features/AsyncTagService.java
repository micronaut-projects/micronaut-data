package io.micronaut.data.neo4j.features;

import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

@Singleton
public class AsyncTagService {

    private final AsyncTagRepository repository;
    private final OtherDriverAsyncTagRepository otherRepository;
    private final ReactiveTagRepository reactiveRepository;

    public AsyncTagService(AsyncTagRepository repository, OtherDriverAsyncTagRepository otherRepository, ReactiveTagRepository reactiveRepository) {
        this.repository = repository;
        this.otherRepository = otherRepository;
        this.reactiveRepository = reactiveRepository;
    }

    @Transactional
    public CompletionStage<Long> saveBothAndCount(String first, String second) {
        return repository.save(new Tag(first))
            .thenCompose(saved -> repository.save(new Tag(second)))
            .thenCompose(saved -> repository.count());
    }

    @Transactional
    public CompletionStage<Tag> saveBothAndFail(String first, String second) {
        return repository.save(new Tag(first))
            .thenCompose(saved -> repository.save(new Tag(second)))
            .thenCompose(saved -> CompletableFuture.failedFuture(new IllegalStateException("Rolled back")));
    }

    @Transactional
    public CompletionStage<Tag> saveWithBothRepositoriesAndFail(String first, String second) {
        return repository.save(new Tag(first))
            .thenCompose(saved -> reactiveRepository.save(new Tag(second)).toFuture())
            .thenCompose(saved -> CompletableFuture.failedFuture(new IllegalStateException("Rolled back")));
    }

    @Transactional
    public CompletionStage<Tag> saveAllAndFail(List<Tag> tags) {
        return repository.saveAll(tags)
            .thenCompose(saved -> CompletableFuture.failedFuture(new IllegalStateException("Rolled back")));
    }

    @Transactional("other")
    public CompletionStage<Long> saveBothAndCountOnOther(String first, String second) {
        return otherRepository.save(new Tag(first))
            .thenCompose(saved -> otherRepository.save(new Tag(second)))
            .thenCompose(saved -> otherRepository.count());
    }

    @Transactional("other")
    public CompletionStage<Tag> saveBothAndFailOnOther(String first, String second) {
        return otherRepository.save(new Tag(first))
            .thenCompose(saved -> otherRepository.save(new Tag(second)))
            .thenCompose(saved -> CompletableFuture.failedFuture(new IllegalStateException("Rolled back")));
    }
}
