package example

import io.micronaut.data.annotation.{Id, Repository}
import io.micronaut.data.model.{Page, Pageable, Slice}
import io.micronaut.data.repository.reactive.ReactorCrudRepository
import jakarta.transaction.Transactional
import reactor.core.publisher.{Flux, Mono}

// tag::repository[]
@Repository // <1>
trait BookRepository extends ReactorCrudRepository[Book, Long]: // <2>

  // tag::read[]
  def find(title: String): Mono[Book]

  def findOne(title: String): Mono[BookDTO]

  def findByPagesGreaterThan(pageCount: Int, pageable: Pageable): Flux[Book]

  def findByTitleLike(title: String, pageable: Pageable): Mono[Page[Book]]

  def list(pageable: Pageable): Mono[Slice[Book]]
  // end::read[]

  @Transactional
  def findByIdAndUpdate(id: Long, update: Book => Unit): Mono[Void] =
    findById(id).doOnNext(book => update(book)).`then`()

  // tag::update[]
  def update(@Id id: Long, pages: Int): Mono[Void]
  // end::update[]

  // tag::delete[]
  def delete(title: String): Mono[Void]
  // end::delete[]
// end::repository[]
