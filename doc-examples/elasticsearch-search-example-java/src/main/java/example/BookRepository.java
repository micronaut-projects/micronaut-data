package example;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.search.elasticsearch.annotation.ElasticsearchRepository;
import io.micronaut.data.model.vector.search.SearchResults;
import io.micronaut.data.repository.CrudRepository;
import io.micronaut.data.repository.SearchRepository;

import java.util.List;

// tag::repository[]
@ElasticsearchRepository
public interface BookRepository extends CrudRepository<Book, String>, SearchRepository<Book, String> { // <1>

    List<Book> findByTitleSearch(String query); // <2>

    SearchResults<Book> searchByTitleSearchAll(String query); // <3>

    List<Book> findByDescriptionSearchPhrase(String query); // <4>

    List<Book> findByTitleSearchPrefix(String query); // <5>

    List<Book> findBySearchAndAuthor(String query, String author); // <6>
    // end::repository[]

    // tag::native[]
    @Query("{\"query\": {\"bool\": {\"must\": {\"match\": {\"title\": \":title\"}}, \"filter\": {\"term\": {\"author\": \":author\"}}}}}")
    SearchResults<Book> titleMatchesBy(String title, String author);
    // end::native[]
    // tag::repository[]
}
// end::repository[]
