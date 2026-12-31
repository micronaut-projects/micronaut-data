package example

import io.micronaut.transaction.TransactionDefinition
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

@Singleton
open class SuspendTxService(private val repository: ParentRepository) {

    @Transactional
    open suspend fun saveAndSuspend(name: String, suspendMillis: Long) {
        repository.save(Parent(name, mutableListOf()))
        delay(suspendMillis)
        repository.save(Parent("$name-after-suspension", mutableListOf()))
    }

    @Transactional
    open suspend fun saveAndAwaitCancellation(name: String, saved: CompletableDeferred<Unit>) {
        repository.save(Parent(name, mutableListOf()))
        saved.complete(Unit)
        awaitCancellation()
    }

    @Transactional
    open suspend fun saveAndFail(name: String) {
        repository.save(Parent(name, mutableListOf()))
        delay(10)
        throw IllegalStateException("failed")
    }

    @Transactional
    open suspend fun saveThenRequiresNewAndFail(name: String) {
        repository.save(Parent(name, mutableListOf()))
        delay(10)
        saveInNewTransaction("$name-new")
        throw IllegalStateException("outer failed")
    }

    @Transactional(propagation = TransactionDefinition.Propagation.REQUIRES_NEW)
    open suspend fun saveInNewTransaction(name: String) {
        repository.save(Parent(name, mutableListOf()))
        delay(10)
    }

    fun count(name: String) = repository.findAll().count { it.name == name }

    fun deleteAll() = repository.deleteAll()
}
