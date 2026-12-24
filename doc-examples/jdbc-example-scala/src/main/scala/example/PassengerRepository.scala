package example

import io.micronaut.data.annotation.Upsert
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

import java.util.concurrent.CompletableFuture

// tag::upsert-repository[]
@JdbcRepository(dialect = Dialect.H2)
trait PassengerRepository extends CrudRepository[Passenger, Long]:

  @Upsert(conflictsOn = Array("email"))
  def upsertByEmail(passenger: Passenger): Passenger

  @Upsert(conflictsOn = Array("email"))
  def upsertByEmail(passengers: Iterable[Passenger]): List[Passenger]

  @Upsert(conflictsOn = Array("email"))
  def upsertByEmailFuture(passenger: Passenger): CompletableFuture[Passenger]

  @Upsert(conflictsOn = Array("email"))
  def upsertByEmailFuture(passengers: Iterable[Passenger]): CompletableFuture[List[Passenger]]
// end::upsert-repository[]
