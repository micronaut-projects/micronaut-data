package example

import io.micronaut.data.annotation.{Id, Repository, Version}
import io.micronaut.data.repository.CrudRepository

// tag::studentRepository[]
@Repository
trait StudentRepository extends CrudRepository[Student, Long]:

  def update(@Id id: Long, @Version version: Long, name: String): Unit

  def delete(@Id id: Long, @Version version: Long): Unit
// end::studentRepository[]
