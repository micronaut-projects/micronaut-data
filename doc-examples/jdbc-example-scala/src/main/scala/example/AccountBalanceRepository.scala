package example

import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import jakarta.transaction.Transactional

import java.math.BigInteger

// tag::forUpdate[]
@JdbcRepository(dialect = Dialect.H2)
abstract class AccountBalanceRepository extends CrudRepository[AccountBalance, Long]:

  def findByIdForUpdate(id: Long): AccountBalance // <1>

  @Transactional // <2>
  def addToBalance(id: Long, amount: BigInteger): Unit =
    val accountBalance = findByIdForUpdate(id) // <3>
    update(accountBalance.addAmount(amount)) // <4>
// end::forUpdate[]
