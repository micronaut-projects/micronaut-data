package example

import io.micronaut.data.annotation.Repository
import io.micronaut.data.repository.CrudRepository
import jakarta.validation.Valid
import jakarta.validation.constraints.Min

@Repository
trait AccountRepository extends CrudRepository[Account @Valid, Long @Min(value = 0)]
