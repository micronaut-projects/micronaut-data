package example

import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import io.micronaut.data.repository.reactive.ReactiveStreamsCrudRepository
import reactor.core.publisher.{Flux, Mono}

@R2dbcRepository(dialect = Dialect.POSTGRES) // <1>
trait AuthorRepository extends ReactiveStreamsCrudRepository[Author, Long]:

  override def findById(id: Long): Mono[Author] // <2>

  override def findAll(): Flux[Author]
