// tag::repository[]
package example

import io.micronaut.data.annotation.{Id, ParameterExpression, Query}
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import jakarta.data.Sort
import jakarta.data.page.{CursoredPage, Page, PageRequest}
import jakarta.data.repository.CrudRepository

@JdbcRepository(dialect = Dialect.H2) // <1>
trait BookRepository extends CrudRepository[Book, Long]: // <2>
// end::repository[]

  // tag::simple[]
  def findByTitle(title: String): Book

  def getByTitle(title: String): Book

  def retrieveByTitle(title: String): Book

  def count(): Long
  // end::simple[]

  // tag::greaterthan[]
  def findByPagesGreaterThan(pageCount: Int): List[Book]
  // end::greaterthan[]

  // tag::logical[]
  def findByPagesGreaterThanOrTitleLike(pageCount: Int, title: String): List[Book]
  // end::logical[]

  // tag::simple-alt[]
  // tag::repository[]
  def find(title: String): Book
  // end::simple-alt[]
  // end::repository[]

  // tag::pageable[]
  def findByPagesGreaterThan(pageCount: Int, pageRequest: PageRequest): List[Book]

  def findByTitleLike(title: String, pageRequest: PageRequest): Page[Book]

  def list(pageRequest: PageRequest): Page[Book]
  // end::pageable[]

  // tag::cursored-pageable[]
  def find(pageRequest: PageRequest): CursoredPage[Book]

  def find(pageRequest: PageRequest, sort: Sort[?]): CursoredPage[Book] // <1>

  def findByPagesBetween(minPageCount: Int, maxPageCount: Int, pageRequest: PageRequest): CursoredPage[Book] // <2>

  def findByTitleStartingWith(title: String, pageRequest: PageRequest): Page[Book] // <3>
  // end::cursored-pageable[]

  // tag::simple-projection[]
  def findTitleByPagesGreaterThan(pageCount: Int): List[String]
  // end::simple-projection[]

  // tag::top-projection[]
  def findTop3ByTitleLike(title: String): List[Book]
  // end::top-projection[]

  // tag::ordering[]
  def listOrderByTitle(): List[Book]

  def listOrderByTitleDesc(): List[Book]
  // end::ordering[]

  // tag::explicit[]
  @Query("SELECT * FROM Book AS b WHERE b.title = :t ORDER BY b.title")
  def listBooks(t: String): List[Book]
  // end::explicit[]

  // tag::save[]
  def persist(entity: Book): Book
  // end::save[]

  // tag::save2[]
  def persist(title: String, pages: Int): Book
  // end::save2[]

  @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
  @ParameterExpression(name = "title", expression = "#{book.title + 'ABC'}")
  @ParameterExpression(name = "pages", expression = "#{book.pages}")
  def insertCustomExp(book: Book): Unit

  // tag::update[]
  def update(@Id id: Long, pages: Int): Unit

  def update(@Id id: Long, title: String): Unit
  // end::update[]

  // tag::update2[]
  def updateByTitle(title: String, pages: Int): Unit
  // end::update2[]

  // tag::deleteall[]
  def deleteAll(): Unit
  // end::deleteall[]

  // tag::deleteone[]
  def delete(title: String): Unit
  // end::deleteone[]

  // tag::deleteby[]
  def deleteByTitleLike(title: String): Unit
  // end::deleteby[]

  // tag::dto[]
  def findOne(title: String): BookDTO
  // end::dto[]

  // tag::native[]
  @Query("select * from book b where b.title like :title limit 5")
  def findBooks(title: String): List[Book]
  // end::native[]
