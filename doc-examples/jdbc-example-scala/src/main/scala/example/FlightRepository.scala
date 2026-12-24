package example

import io.micronaut.data.annotation.Upsert
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

import java.util.concurrent.CompletableFuture

// tag::upsert-repository[]
@JdbcRepository(dialect = Dialect.H2)
trait FlightRepository extends CrudRepository[Flight, String]:

  def upsert(flight: Flight): Unit

  def upsertAll(flights: Iterable[Flight]): Unit

  @Upsert
  def put(flight: Flight): Unit

  @Upsert
  def put(flights: Iterable[Flight]): Unit

  @Upsert
  def upsertFuture(flight: Flight): CompletableFuture[Void]

  @Upsert
  def upsertFuture(flights: Iterable[Flight]): CompletableFuture[Void]
// end::upsert-repository[]
