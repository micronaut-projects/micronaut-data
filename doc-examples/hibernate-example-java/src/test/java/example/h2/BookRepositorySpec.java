package example.h2;

import example.Book;
import example.BookRepository;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@MicronautTest
class BookRepositorySpec extends example.BookRepositorySpec {

    @Inject
    BookRepository books;

    @Test
    void testNativeQuery() { // Not on Oracle, which has no LIMIT
        books.insertMany(List.of(new Book("The Stand", 1000), new Book("Pet Cemetery", 400)));

        assertEquals(List.of("The Stand"), books.findNativeBooks("The%").stream().map(Book::getTitle).toList());
    }
}
