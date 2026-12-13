package example

import io.micronaut.data.annotation.QueryHint
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository
import io.micronaut.transaction.annotation.Transactional

// tag::forUpdate[]
@JdbcRepository(dialect = Dialect.H2)
abstract class AccountBalanceRepository implements CrudRepository<AccountBalance, Long> {

    abstract AccountBalance findByIdForUpdate(Long id) // <1>

    @Transactional // <2>
    void addToBalance(Long id, BigInteger amount) {
        AccountBalance accountBalance = findByIdForUpdate(id) // <3>
        accountBalance.addAmount(amount)
        update(accountBalance) // <4>
    }
// end::forUpdate[]

    // tag::lockTimeout[]
    @QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2") // <1>
    abstract List<AccountBalance> findAllOrderByIdForUpdate()

    @QueryHint(name = "jakarta.persistence.lock.timeout", value = "0") // <2>
    abstract Optional<AccountBalance> getByIdForUpdate(Long id)
    // end::lockTimeout[]
// tag::forUpdate[]
}
// end::forUpdate[]
