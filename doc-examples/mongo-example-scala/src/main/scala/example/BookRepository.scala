package example

import com.mongodb.client.model.ReturnDocument
import io.micronaut.data.annotation.Id
import io.micronaut.data.mongodb.annotation.{MongoAggregateQuery, MongoDeleteQuery, MongoFindQuery, MongoRepository, MongoUpdateQuery, MongoUpdateReturningQuery}
import io.micronaut.data.repository.CrudRepository
import org.bson.types.ObjectId

// tag::repository[]
@MongoRepository // <1>
trait BookRepository extends CrudRepository[Book, ObjectId]: // <2>

  def find(title: String): Book
// end::repository[]

  // tag::update[]
  def update(@Id id: ObjectId, pages: Int): Unit

  def update(@Id id: ObjectId, title: String): Unit
  // end::update[]

  def findOne(title: String): BookDTO

  // tag::custom[]
  @MongoFindQuery(filter = "{title:{$regex: :t}}", sort = "{title: 1}")
  def customFind(t: String): List[Book]

  @MongoAggregateQuery("[{$match: {title:{$regex: :t}}}, {$sort: {title: 1}}, {$project: {title: 1, pages: 1}}]")
  def customAggregate(t: String): List[BookDTO]

  @MongoUpdateQuery(filter = "{title:{$regex: :t}}", update = "{$set:{pages: 100}}")
  def customUpdate(t: String): Unit

  @MongoDeleteQuery(filter = "{title:{$regex: :t}}", collation = "{locale:'en_US', numericOrdering:true}")
  def customDelete(t: String): Unit
  // end::custom[]

  // tag::updateReturning[]
  @MongoUpdateReturningQuery(filter = "{_id: {$eq: :id}}", update = "{$inc:{pages: 1}}", returnDocument = ReturnDocument.AFTER)
  def incrementPagesAfter(id: ObjectId): Book
  // end::updateReturning[]
