package example

// tag::repository[]
import io.micronaut.data.annotation.Id
import io.micronaut.data.cosmos.annotation.CosmosRepository
import io.micronaut.data.model.{Pageable, Slice}
import io.micronaut.data.repository.CrudRepository

@CosmosRepository // <1>
trait BookRepository extends CrudRepository[Book, String]: // <2>

  def find(title: String): Book
  // end::repository[]

  def findByPagesGreaterThan(pageCount: Int, pageable: Pageable): List[Book]

  def list(pageable: Pageable): Slice[Book]

  // tag::update[]
  def update(@Id id: String, pages: Int): Unit

  def update(@Id id: String, title: String): Unit
  // end::update[]

  def findOne(title: String): BookDTO
