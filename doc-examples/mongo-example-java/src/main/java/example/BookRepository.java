
// tag::repository[]
package example;

import com.mongodb.client.model.ReturnDocument;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Slice;
import io.micronaut.data.mongodb.annotation.MongoAggregateQuery;
import io.micronaut.data.mongodb.annotation.MongoDeleteQuery;
import io.micronaut.data.mongodb.annotation.MongoFindQuery;
import io.micronaut.data.mongodb.annotation.MongoRepository;
import io.micronaut.data.mongodb.annotation.MongoUpdateQuery;
import io.micronaut.data.mongodb.annotation.MongoUpdateReturningQuery;
import io.micronaut.data.repository.CrudRepository;
import org.bson.types.ObjectId;

import java.util.List;


@MongoRepository // <1>
interface BookRepository extends CrudRepository<Book, ObjectId> { // <2>
// end::repository[]

    // tag::simple[]
    Book findByTitle(String title);

    Book getByTitle(String title);

    Book retrieveByTitle(String title);
    // end::simple[]

    // tag::greaterthan[]
    List<Book> findByPagesGreaterThan(int pageCount);
    // end::greaterthan[]

    // tag::logical[]
    List<Book> findByPagesGreaterThanOrTitleRegex(int pageCount, String title);
    // end::logical[]

    // tag::simple-alt[]
    // tag::repository[]
    Book find(String title);
    // end::simple-alt[]
    // end::repository[]

    // tag::pageable[]
    List<Book> findByPagesGreaterThan(int pageCount, Pageable pageable);

    Page<Book> findByTitleRegex(String title, Pageable pageable);

    Slice<Book> list(Pageable pageable);
    // end::pageable[]

    // tag::simple-projection[]
    List<String> findTitleByPagesGreaterThan(int pageCount);
    // end::simple-projection[]

    // tag::top-projection[]
    List<Book> findTop3ByTitleRegex(String title);
    // end::top-projection[]

    // tag::ordering[]
    List<Book> listOrderByTitle();

    List<Book> listOrderByTitleDesc();
    // end::ordering[]

    // tag::save[]
    Book persist(Book entity);
    // end::save[]

    // tag::save2[]
    Book persist(String title, int pages);
    // end::save2[]

    // tag::update[]
    void update(@Id ObjectId id, int pages);

    void update(@Id ObjectId id, String title);
    // end::update[]

    // tag::update2[]
    void updateByTitle(String title, int pages);
    // end::update2[]

    // tag::deleteall[]
    @Override
    void deleteAll();
    // end::deleteall[]

    // tag::deleteone[]
    void delete(String title);
    // end::deleteone[]

    // tag::deleteby[]
    void deleteByTitleRegex(String title);
    // end::deleteby[]

    // tag::dto[]
    BookDTO findOne(String title);
    // end::dto[]

    // tag::custom[]
    @MongoFindQuery(filter = "{title:{$regex: :t}}", sort = "{title: 1}")
    List<Book> customFind(String t);

    @MongoAggregateQuery("[{$match: {title:{$regex: :t}}}, {$sort: {title: 1}}, {$project: {title: 1, pages: 1}}]")
    List<BookDTO> customAggregate(String t);

    @MongoUpdateQuery(filter = "{title:{$regex: :t}}", update = "{$set:{pages: 100}}")
    void customUpdate(String t);

    @MongoDeleteQuery(filter = "{title:{$regex: :t}}", collation = "{locale:'en_US', numericOrdering:true}")
    void customDelete(String t);
    // end::custom[]

    // tag::updateReturning[]
    @MongoUpdateReturningQuery(filter = "{_id: {$eq: :id}}", update = "{$inc:{pages: 1}}", returnDocument = ReturnDocument.AFTER)
    Book incrementPagesAfter(ObjectId id);
    // end::updateReturning[]

// tag::repository[]
}
// end::repository[]
