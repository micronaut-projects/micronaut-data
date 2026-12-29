package example

import io.micronaut.data.age.annotation.AgeRepository
import io.micronaut.data.repository.CrudRepository

// tag::repository[]
@AgeRepository // <1>
trait MovieRepository extends CrudRepository[Movie, String]: // <2>

  def findByDirectorsName(name: String): List[Movie] // <3>

  def findByReleasedGreaterThanOrderByReleased(year: Int): List[Movie]
// end::repository[]
