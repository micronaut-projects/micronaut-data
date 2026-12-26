package example

import io.micronaut.data.annotation.Join
import io.micronaut.data.mongodb.annotation.{MongoAggregateOptions, MongoCollation, MongoFindOptions, MongoRepository}
import io.micronaut.data.repository.CrudRepository
import org.bson.types.ObjectId

import java.util.Optional

// tag::options[]
@MongoFindOptions(allowDiskUse = true, maxTimeMS = 1000)
@MongoAggregateOptions(allowDiskUse = true, maxTimeMS = 100)
@MongoCollation("{ locale: 'en_US', numericOrdering: true}")
@MongoRepository
trait SaleRepository extends CrudRepository[Sale, ObjectId]:
// end::options[]

  @Join("product")
  @Join("product.manufacturer")
  override def findById(id: ObjectId): Optional[Sale]

  @Join("product")
  @Join("product.manufacturer")
  def findByQuantity(quantity: Quantity): Optional[Sale]
