package example

import io.micronaut.data.annotation.Query
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.{Page, Pageable, Slice, Sort}
import io.micronaut.data.repository.CrudRepository

@JdbcRepository(dialect = Dialect.H2)
trait PagedBookRepository extends CrudRepository[Book, Long]:

  // tag::explicit[]
  @Query(
    value = "SELECT book_.* FROM book book_ WHERE book_.pages > :pages", // <1>
    countQuery = "SELECT COUNT(*) FROM book book_ WHERE book_.pages > :pages" // <2>
  )
  def findLongBooks(pages: Int, pageable: Pageable): Page[Book]

  @Query("SELECT book_.* FROM book book_ WHERE book_.pages > :pages") // <3>
  def sliceLongBooks(pages: Int, pageable: Pageable): Slice[Book]

  @Query("SELECT book_.* FROM book book_ WHERE book_.pages > :pages") // <3>
  def listLongBooks(pages: Int, pageable: Pageable): List[Book]

  @Query("SELECT book_.* FROM book book_ WHERE book_.pages > :pages") // <4>
  def listLongBooksSorted(pages: Int, sort: Sort): List[Book]
  // end::explicit[]

  // tag::native[]
  @Query(
    value = "SELECT * FROM book b WHERE b.title LIKE :title",
    countQuery = "SELECT COUNT(*) FROM book b WHERE b.title LIKE :title",
    nativeQuery = true // <1>
  )
  def searchByTitle(title: String, pageable: Pageable): Page[Book]
  // end::native[]

  def list(pageable: Pageable): Page[BookSummary]
