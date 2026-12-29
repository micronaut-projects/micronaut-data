package example

import io.micronaut.data.annotation.Join
import io.micronaut.data.annotation.sql.Procedure
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.r2dbc.annotation.R2dbcRepository
import io.micronaut.data.repository.reactive.ReactiveStreamsCrudRepository
import jakarta.transaction.Transactional
import org.reactivestreams.Publisher
import reactor.core.publisher.{Flux, Mono}

import java.lang.Iterable as JIterable

@R2dbcRepository(dialect = Dialect.POSTGRES) // <1>
trait BookRepository extends ReactiveStreamsCrudRepository[Book, Long]:

  @Join("author")
  override def findById(id: Long): Mono[Book] // <2>

  @Join("author")
  override def findAll(): Flux[Book]

  // tag::mandatory[]
  @Transactional(Transactional.TxType.MANDATORY)
  override def save[S <: Book](entity: S): Publisher[S]

  @Transactional(Transactional.TxType.MANDATORY)
  override def saveAll[S <: Book](entities: JIterable[S]): Publisher[S]
  // end::mandatory[]

  // tag::procedure[]
  @Procedure
  def calculateSum(bookId: Long): Mono[Long]
  // end::procedure[]
