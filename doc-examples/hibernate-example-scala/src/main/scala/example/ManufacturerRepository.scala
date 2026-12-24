package example

import io.micronaut.data.annotation.Repository
import io.micronaut.data.repository.CrudRepository

@Repository
trait ManufacturerRepository extends CrudRepository[Manufacturer, Long]:

  def save(name: String): Manufacturer
