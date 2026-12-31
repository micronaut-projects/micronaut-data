package example

import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Inject
import jakarta.inject.Singleton
import jakarta.transaction.Transactional
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import javax.sql.DataSource

@Requires(property = "spec.name", value = "SpringSuspendTxTest")
@Singleton
open class SpringSuspendTxService {

    @Transactional
    open suspend fun suspendInTransaction() {
        delay(5)
    }
}

@MicronautTest(transactional = false)
@Property(name = "spec.name", value = "SpringSuspendTxTest")
@Property(name = "datasources.default.name", value = "mydb")
@Property(name = "datasources.default.transactionManager", value = "springJdbc")
@Property(name = "datasources.default.max-active", value = "2")
@Property(name = "datasources.default.max-idle", value = "2")
@Property(name = "datasources.default.initial-size", value = "2")
@Property(name = "datasources.default.max-wait", value = "1000")
class SpringSuspendTxTest {

    @Inject
    lateinit var service: SpringSuspendTxService

    @Inject
    lateinit var dataSource: DataSource

    @Test
    fun `suspend methods do not leak connections of the Spring transaction manager`() {
        // Spring binds a transaction to the thread that began it, so suspend methods keep the CompletionStage path
        repeat(4) {
            runCatching { runBlocking { service.suspendInTransaction() } }
        }

        val raw = DelegatingDataSource.unwrapDataSource(dataSource)
        val connections = (1..2).map { raw.connection }
        connections.forEach { it.close() }
    }
}
