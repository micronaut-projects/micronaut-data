package io.micronaut.data.neo4j.features;

import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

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

    /**
     * @param renamed The tag to update first
     * @param first   The name of a tag to save then
     * @param written Completed once both are done
     * @param resume  What the method waits for then
     * @param second  The name of a tag to save afterwards
     * @param done    Completed when the work ends, which does not end as the returned stage is cancelled
     * @return The number of tags
     */
    @Transactional
    public CompletionStage<Long> renameAndWait(Tag renamed, String first, CompletableFuture<Void> written, CompletableFuture<Void> resume,
                                               String second, CompletableFuture<Object> done) {
        PropagatedContext transaction = PropagatedContext.get();
        CompletionStage<Long> work = repository.update(renamed)
            .thenCompose(updated -> repository.save(new Tag(first)))
            .thenCompose(saved -> {
                written.complete(null);
                return resume;
            })
            .thenCompose(resumed -> transaction.propagate(() -> repository.save(new Tag(second))))
            .thenCompose(saved -> repository.count());
        work.whenComplete((count, failure) -> done.complete(failure == null ? count : failure));
        return work.thenApply(count -> count);
    }

    @Transactional
    public CompletionStage<Void> saveAndWait(String name, CompletableFuture<Void> written, CompletableFuture<Void> resume) {
        return repository.save(new Tag(name)).thenCompose(saved -> {
            written.complete(null);
            return resume;
        });
    }

    /**
     * Calls a method that joins its transaction, cancels it once that has written, and goes on as if nothing happened.
     *
     * @param name The name of the tag that the cancelled method saves
     * @return Completed when the transaction has ended
     */
    @Transactional
    public CompletionStage<String> cancelJoinedMethod(String name) {
        CompletableFuture<Void> written = new CompletableFuture<>();
        CompletableFuture<Void> joined = saveAndWait(name, written, new CompletableFuture<>()).toCompletableFuture();
        return written.thenApply(done -> {
            joined.cancel(true);
            return "recovered";
        });
    }

    @Transactional
    public CompletionStage<Tag> saveBothOnExecutorAndFail(String first, String second, Executor executor) {
        PropagatedContext transaction = PropagatedContext.get();
        return repository.save(new Tag(first))
            .thenComposeAsync(saved -> transaction.propagate(() -> repository.save(new Tag(second))), executor)
            .thenCompose(saved -> CompletableFuture.failedFuture(new IllegalStateException("Rolled back")));
    }

    @Transactional
    public void saveInBlockingTransactionAndFail(String name) {
        repository.save(new Tag(name)).toCompletableFuture().join();
        throw new IllegalStateException("Rolled back");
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
