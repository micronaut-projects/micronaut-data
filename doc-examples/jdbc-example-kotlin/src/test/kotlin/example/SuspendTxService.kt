package example

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.connection.ConnectionSynchronization
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.TransactionOperations
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.util.concurrent.atomic.AtomicReference

@MappedEntity("suspend_tx_item")
data class SuspendTxItem(@field:Id @field:GeneratedValue var id: Long? = null, val name: String)

@JdbcRepository(dialect = Dialect.H2)
interface SuspendTxItemRepository : CrudRepository<SuspendTxItem, Long> {
    fun countByName(name: String): Long
}

@JdbcRepository(dialect = Dialect.H2)
interface SuspendTxItemCoroutineRepository : CoroutineCrudRepository<SuspendTxItem, Long> {
    @Transactional(propagation = TransactionDefinition.Propagation.MANDATORY)
    suspend fun findByName(name: String): SuspendTxItem?
}

@Singleton
open class SuspendTxService(
    private val repository: SuspendTxItemRepository,
    private val coroutineRepository: SuspendTxItemCoroutineRepository,
    private val transactionOperations: TransactionOperations<Connection>
) {

    @Transactional
    open suspend fun saveAndSuspend(name: String, suspendMillis: Long) {
        repository.save(SuspendTxItem(name = name))
        delay(suspendMillis)
        repository.save(SuspendTxItem(name = "$name-after-suspension"))
    }

    @Transactional
    open suspend fun saveWithSuspendRepository(name: String): SuspendTxItem {
        repository.save(SuspendTxItem(name = name))
        return coroutineRepository.save(SuspendTxItem(name = "$name-suspend-repository"))
    }

    @Transactional
    open suspend fun findInJoinedRepositoryTransaction(name: String): SuspendTxItem? = coroutineRepository.findByName(name)

    @Transactional
    open suspend fun saveAndAwaitCancellation(name: String, saved: CompletableDeferred<Unit>) {
        repository.save(SuspendTxItem(name = name))
        saved.complete(Unit)
        awaitCancellation()
    }

    @Transactional
    open suspend fun saveAndRecordThreads(name: String, threads: MutableList<String>) {
        threads.add(Thread.currentThread().name)
        repository.save(SuspendTxItem(name = name))
        delay(10)
        threads.add(Thread.currentThread().name)
    }

    @Transactional
    open suspend fun saveAndFail(name: String) {
        repository.save(SuspendTxItem(name = name))
        delay(10)
        throw IllegalStateException("failed")
    }

    @Transactional(noRollbackFor = [IllegalArgumentException::class])
    open suspend fun saveAndFailWithoutRollback(name: String) {
        repository.save(SuspendTxItem(name = name))
        delay(10)
        throw IllegalArgumentException("failed without rollback")
    }

    @Transactional
    open suspend fun saveThenJoin(name: String, fail: Boolean) {
        repository.save(SuspendTxItem(name = name))
        delay(10)
        saveAndSuspend("$name-joined", 10)
        if (fail) {
            throw IllegalStateException("outer failed")
        }
    }

    @Transactional
    open suspend fun saveThenRequiresNewAndFail(name: String) {
        repository.save(SuspendTxItem(name = name))
        delay(10)
        saveInNewTransaction("$name-new")
        throw IllegalStateException("outer failed")
    }

    @Transactional(propagation = TransactionDefinition.Propagation.REQUIRES_NEW)
    open suspend fun saveInNewTransaction(name: String) {
        repository.save(SuspendTxItem(name = name))
        delay(10)
    }

    @Transactional(readOnly = true)
    open suspend fun isReadOnly(): Boolean {
        delay(10)
        return transactionOperations.findTransactionStatus().orElseThrow().transactionDefinition.isReadOnly.orElse(false)
    }

    @Transactional
    open suspend fun saveOnOtherDispatcher(name: String, dispatcher: CoroutineDispatcher, fail: Boolean) {
        repository.save(SuspendTxItem(name = name))
        withContext(dispatcher) {
            repository.save(SuspendTxItem(name = "$name-other-dispatcher"))
        }
        if (fail) {
            throw IllegalStateException("failed")
        }
    }

    /**
     * Ends with a tail call, so the method completes on the thread that completes [delay].
     */
    @Transactional
    open suspend fun saveAndEndWithDelay(name: String, releaseThread: AtomicReference<String>) {
        repository.save(SuspendTxItem(name = name))
        transactionOperations.findTransactionStatus().orElseThrow().connectionStatus.registerSynchronization(
            object : ConnectionSynchronization {
                override fun executionComplete() {
                    releaseThread.set(Thread.currentThread().name)
                }
            }
        )
        delay(10)
    }

    fun count(name: String) = repository.countByName(name)

    fun deleteAll() = repository.deleteAll()
}
