package example

import io.micronaut.data.annotation.Query
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.CrudRepository

@JdbcRepository(dialect = Dialect.H2)
trait UserRepository extends CrudRepository[User, Long]: // <1>

  @Query("UPDATE users SET userEnabled = false WHERE id = :id") // <2>
  override def deleteById(id: Long): Unit

  @Query("SELECT * FROM users WHERE userEnabled = false") // <3>
  def findDisabled(): List[User]
