package example

import io.micronaut.data.annotation.Upsert
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import io.micronaut.data.repository.CrudRepository
import reactor.core.publisher.{Flux, Mono}

// tag::upsert-repository[]
@R2dbcRepository(dialect = Dialect.POSTGRES)
trait FlightRepository extends CrudRepository[Flight, String]:

  @Upsert
  def upsertMono(flight: Flight): Mono[Flight]

  @Upsert
  def upsertFlux(flights: Iterable[Flight]): Flux[Flight]
// end::upsert-repository[]
