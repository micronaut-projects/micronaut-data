package example;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Property;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.Slice;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Property(name = "datasources.default.name", value = "mydb")
@Property(name = "jpa.default.properties.hibernate.hbm2ddl.auto", value = "create-drop")
public abstract class BookRepositorySpec {

    // tag::inject[]
    @Inject
    BookRepository bookRepository;
    // end::inject[]

    @Inject
    AbstractBookRepository abstractBookRepository;

    protected BookRepositorySpec() {
    }

    // tag::metadata[]
    @Inject
    BeanContext beanContext;

    @Test
    protected void testAnnotationMetadata() {
        String query = beanContext.getBeanDefinition(BookRepository.class) // <1>
                .getRequiredMethod("find", String.class) // <2>
                .getAnnotationMetadata().stringValue(Query.class) // <3>
                .orElse(null);

        assertEquals( // <4>
                "SELECT book_ FROM example.Book AS book_ WHERE (book_.title = :p1)", query);

    }
    // end::metadata[]

    @AfterEach
    public void cleanup() {
        bookRepository.deleteAll();
    }

    @Test
    protected void testCrud() {
        assertNotNull(bookRepository);

        // Create: Save a new book
        // tag::save[]
        Book book = new Book();
        book.setTitle("The Stand");
        book.setPages(1000);
        bookRepository.save(book);
        // end::save[]
        Long id = book.getId();
        assertNotNull(id);

        // Read: Read a book from the database
        // tag::read[]
        book = bookRepository.findById(id).orElse(null);
        // end::read[]
        assertNotNull(book);
        assertEquals("The Stand", book.getTitle());

        // Check the count
        assertEquals(1, bookRepository.count());
        assertTrue(bookRepository.findAll().iterator().hasNext());

        // Update: Update the book and save it again
        // tag::update[]
        book.setTitle("Changed");
        bookRepository.save(book);
        // end::update[]
        book = bookRepository.findById(id).orElse(null);
        assertEquals("Changed", book.getTitle());

        // Partially update book via executeUpdate
        bookRepository.updatePages(id, 1200);
        book = bookRepository.findById(id).orElse(null);
        assertEquals(1200, book.getPages());

        // Delete: Delete the book
        // tag::delete[]
        bookRepository.deleteById(id);
        // end::delete[]
        assertEquals(0, bookRepository.count());
    }

    @Test
    protected void testExpressions() {
        assertEquals(0, bookRepository.count());

        Book book = new Book();
        book.setTitle("The Stand");
        book.setPages(1000);
        bookRepository.insertCustomExp(book);
        assertNull(book.getId()); // Custom query doesn't update generated ID
        assertEquals(1, bookRepository.count());
        Iterator<Book> iterator = bookRepository.findAll().iterator();
        assertTrue(iterator.hasNext());

        book = iterator.next();
        assertNotNull(book);
        assertEquals("The StandABC", book.getTitle()); // Modified by expression

    }

    @Test
    protected void testPageable() {
        // tag::saveall[]
        bookRepository.saveAll(Arrays.asList(new Book("The Stand", 1000), new Book("The Shining", 600),
                new Book("The Power of the Dog", 500), new Book("The Border", 700),
                new Book("Along Came a Spider", 300), new Book("Pet Cemetery", 400), new Book("A Game of Thrones", 900),
                new Book("A Clash of Kings", 1100)));
        // end::saveall[]

        // tag::pageable[]
        Slice<Book> slice = bookRepository.list(Pageable.from(0, 3));
        List<Book> resultList = bookRepository.findByPagesGreaterThan(500, Pageable.from(0, 3));
        Page<Book> page = bookRepository.findByTitleLike("The%", Pageable.from(0, 3));
        // end::pageable[]

        assertEquals(3, slice.getNumberOfElements());
        assertEquals(3, resultList.size());
        assertEquals(3, page.getNumberOfElements());
        assertEquals(4, page.getTotalSize());

        List<Book> results = abstractBookRepository.findByTitle("The Shining");

        assertEquals(1, results.size());
    }

    @Test
    protected void testCustomUpdateQueries() {
        Book one = bookRepository.save(new Book("One", 100));
        Book two = bookRepository.save(new Book("Two", 100));
        Book three = bookRepository.save(new Book("Three", 100));

        bookRepository.updateOne(changed(one, "First"));
        bookRepository.updateMany(List.of(changed(two, "Second"), changed(three, "Third")));

        assertTitle(one, "First");
        assertTitle(two, "Second");
        assertTitle(three, "Third");
    }

    private void assertTitle(Book book, String title) {
        // The database can have other books with this title
        assertTrue(bookRepository.listBooks(title).stream().anyMatch(found -> found.getId().equals(book.getId())));
    }

    @Test
    protected void testNativeQuery() {
        bookRepository.insertOne(new Book("Pet Cemetery", 400));
        for (int i = 1; i <= 6; i++) {
            bookRepository.insertOne(new Book("The Stand " + i, 1000));
        }

        List<Book> books = bookRepository.findNativeBooks("The%");
        assertEquals(5, books.size());
        assertTrue(books.stream().allMatch(book -> book.getTitle().startsWith("The")));

        books = bookRepository.findNativeBooks("Pet%");
        assertFalse(books.isEmpty());
        assertTrue(books.stream().allMatch(book -> book.getTitle().startsWith("Pet")));
    }

    private static Book changed(Book book, String title) {
        Book changed = new Book(title, book.getPages());
        changed.setId(book.getId());
        return changed;
    }

    @Test
    protected void testDto() {
        bookRepository.save(new Book("The Shining", 400));
        BookDTO book = bookRepository.findOne("The Shining");

        assertEquals("The Shining", book.getTitle());
    }
}
