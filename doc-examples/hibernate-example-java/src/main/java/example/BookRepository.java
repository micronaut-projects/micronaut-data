
// tag::repository[]
package example;

import io.micronaut.context.annotation.Parameter;
import io.micronaut.data.annotation.Fetch;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.ParameterExpression;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.QueryHint;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Slice;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.stream.Stream;

@Repository // <1>
public interface BookRepository extends CrudRepository<Book, Long> { // <2>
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
    List<Book> findByPagesGreaterThanOrTitleLike(int pageCount, String title);
    // end::logical[]

    // tag::simple-alt[]
    // tag::repository[]
    Book find(String title);
    // end::simple-alt[]
    // end::repository[]

    // tag::pageable[]
    List<Book> findByPagesGreaterThan(int pageCount, Pageable pageable);

    Page<Book> findByTitleLike(String title, Pageable pageable);

    Slice<Book> list(Pageable pageable);
    // end::pageable[]

    // tag::simple-projection[]
    List<String> findTitleByPagesGreaterThan(int pageCount);
    // end::simple-projection[]

    // tag::top-projection[]
    List<Book> findTop3ByTitleLike(String title);
    // end::top-projection[]

    // tag::ordering[]
    List<Book> listOrderByTitle();

    List<Book> listOrderByTitleDesc();
    // end::ordering[]

    // tag::explicit[]
    @Query("FROM Book b WHERE b.title = :t ORDER BY b.title")
    List<Book> listBooks(String t);
    // end::explicit[]

    // tag::save[]
    @Override
    Book save(Book entity);
    // end::save[]

    // tag::inserts[]
    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    @ParameterExpression(name = "title", expression = "#{book.title + 'ABC'}")
    @ParameterExpression(name = "pages", expression = "#{book.pages}")
    void insertCustomExp(Book book);

    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    void insertOne(Book book);

    @Query("INSERT INTO Book(title, pages) VALUES (:title, :pages)")
    void insertMany(Iterable<Book> books);
    // end::inserts[]

    // tag::save2[]
    Book persist(String title, int pages);
    // end::save2[]

    // tag::update[]
    @Override
    Book update(Book newBook);
    // end::update[]

    // tag::update1[]
    void update(@Id Long id, int pages);
    // end::update1[]

    // tag::update2[]
    void updateByTitle(String title, int pages);
    // end::update2[]

    // tag::update3[]
    @QueryHint(name = "jakarta.persistence.FlushModeType", value = "AUTO")
    void updatePages(@Id Long id, @Parameter("pages") int pages);
    // end::update3[]

    // tag::updateCustomQuery[]
    @Query("UPDATE Book SET title = :title where id = :id")
    void updateOne(Book book);

    @Query("UPDATE Book SET title = :title where id = :id")
    void updateMany(Iterable<Book> books);
    // end::updateCustomQuery[]

    // tag::deleteall[]
    @Override
    void deleteAll();
    // end::deleteall[]

    // tag::deleteCustomQuery[]
    @Query("DELETE FROM Book WHERE title = :title")
    void deleteOne(Book book);

    @Query("DELETE FROM Book WHERE title = :title")
    void deleteMany(Iterable<Book> books);
    // end::deleteCustomQuery[]

    // tag::deleteone[]
    void delete(String title);
    // end::deleteone[]

    // tag::deleteby[]
    void deleteByTitleLike(String title);
    // end::deleteby[]

    // tag::dto[]
    BookDTO findOne(String title);
    // end::dto[]

    // tag::native[]
    @Query(value = "select * from book b where b.title like :title fetch first 5 rows only",
           nativeQuery = true)
    List<Book> findNativeBooks(String title);
    // end::native[]

    // tag::stream_projection[]
    @Fetch(1000)
    Stream<BookDTO> listAll();
    // end::stream_projection[]

// tag::repository[]
}
// end::repository[]
