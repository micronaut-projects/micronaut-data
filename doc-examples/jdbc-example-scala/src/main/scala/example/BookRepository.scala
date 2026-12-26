// tag::repository[]
package example

import io.micronaut.data.annotation.sql.Procedure
import io.micronaut.data.annotation.{Id, Join, ParameterExpression, Query}
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.model.{CursoredPage, CursoredPageable, Page, Pageable, Slice}
import io.micronaut.data.repository.CrudRepository

@JdbcRepository(dialect = Dialect.H2) // <1>
trait BookRepository extends CrudRepository[Book, Long]: // <2>
// end::repository[]

  // tag::simple[]
  def findByTitle(title: String): Book

  def getByTitle(title: String): Book

  def retrieveByTitle(title: String): Book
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
  def findByPagesGreaterThan(pageCount: Int, pageable: Pageable): List[Book]

  def findByTitleLike(title: String, pageable: Pageable): Page[Book]

  def list(pageable: Pageable): Slice[Book]
  // end::pageable[]

  // tag::cursored-pageable[]
  def find(pageable: CursoredPageable): CursoredPage[Book] // <1>

  def findByPagesBetween(minPageCount: Int, maxPageCount: Int, pageable: Pageable): CursoredPage[Book] // <2>

  def findByTitleStartingWith(title: String, pageable: Pageable): Page[Book] // <3>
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
  override def deleteAll(): Unit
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

  // tag::procedure[]
  @Procedure
  def calculateSum(bookId: Long): Long
  // end::procedure[]

  // tag::onetomanycustom[]
  @Query("""
    SELECT book_.*,
           reviews_.id AS reviews_id, reviews_.reviewer AS reviews_reviewer,
           reviews_.content AS reviews_content, reviews_.book_id AS reviews_book_id
    FROM book book_ INNER JOIN review reviews_ ON book_.id = reviews_.book_id
    WHERE book_.title = :title
    """)
  @Join("reviews")
  def searchBooksByTitle(title: String): List[Book]
  // end::onetomanycustom[]
