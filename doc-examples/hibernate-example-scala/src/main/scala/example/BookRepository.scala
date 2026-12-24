// tag::repository[]
package example

import io.micronaut.context.annotation.Parameter
import io.micronaut.data.annotation.{Fetch, Id, ParameterExpression, Query, QueryHint, Repository}
import io.micronaut.data.model.{Page, Pageable, Slice}
import io.micronaut.data.repository.CrudRepository

import java.util.stream.Stream

@Repository // <1>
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
  @Query("FROM Book b WHERE b.title = :t ORDER BY b.title")
  def listBooks(t: String): List[Book]
  // end::explicit[]

  // tag::save[]
  override def save[S <: Book](entity: S): S
  // end::save[]

  // tag::inserts[]
  @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
  @ParameterExpression(name = "title", expression = "#{book.title + 'ABC'}")
  @ParameterExpression(name = "pages", expression = "#{book.pages}")
  def insertCustomExp(book: Book): Unit

  @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
  def insertOne(book: Book): Unit

  @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
  def insertMany(books: Iterable[Book]): Unit
  // end::inserts[]

  // tag::save2[]
  def persist(title: String, pages: Int): Book
  // end::save2[]

  // tag::update[]
  override def update[S <: Book](newBook: S): S
  // end::update[]

  // tag::update1[]
  def update(@Id id: Long, pages: Int): Unit
  // end::update1[]

  // tag::update2[]
  def updateByTitle(title: String, pages: Int): Unit
  // end::update2[]

  // tag::update3[]
  @QueryHint(name = "jakarta.persistence.FlushModeType", value = "AUTO")
  def updatePages(@Id id: Long, @Parameter("pages") pages: Int): Unit
  // end::update3[]

  // tag::updateCustomQuery[]
  @Query("UPDATE book SET title = :title where id = :id")
  def updateOne(book: Book): Unit

  @Query("UPDATE book SET title = :title where id = :id")
  def updateMany(books: Iterable[Book]): Unit
  // end::updateCustomQuery[]

  // tag::deleteall[]
  override def deleteAll(): Unit
  // end::deleteall[]

  // tag::deleteCustomQuery[]
  @Query("DELETE FROM Book WHERE title = :title")
  def deleteOne(book: Book): Unit

  @Query("DELETE FROM Book WHERE title = :title")
  def deleteMany(books: Iterable[Book]): Unit
  // end::deleteCustomQuery[]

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
  @Query(value = "select * from books b where b.title like :title limit 5", nativeQuery = true)
  def findNativeBooks(title: String): List[Book]
  // end::native[]

  // tag::stream_projection[]
  @Fetch(1000)
  def listAll(): Stream[BookDTO]
  // end::stream_projection[]
