package example

import io.micronaut.data.annotation.{Fetch, Query, Repository}
import io.micronaut.data.repository.CrudRepository

import java.util.stream.Stream

@Repository
trait UserRepository extends CrudRepository[User, Long]:

  @Query("UPDATE Users SET enabled = false WHERE id = :id")
  override def deleteById(id: Long): Unit

  @Query("FROM Users WHERE enabled = false")
  def findDisabled(): List[User]

  // tag::fetch_size_streaming[]
  /** Retrieves all users from the data store in batches.
    *
    * The returned Stream is lazily evaluated, meaning that it will only fetch data as it is consumed.
    * The fetch size is set to 1500, which controls the number of rows fetched from the database at a time.
    * It is the caller's responsibility to close the Stream to release any underlying resources.
    *
    * @return a Stream of all enabled users
    */
  @Fetch(1500)
  def listAll(): Stream[User]

  /** Retrieves all users from the data store.
    *
    * The returned Stream is lazily evaluated, meaning that it will only fetch data as it is consumed.
    * It is the caller's responsibility to close the Stream to release any underlying resources.
    *
    * @return a Stream of all users
    */
  def queryAll(): Stream[User]
  // end::fetch_size_streaming[]
