package example;

import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@MicronautTest(transactional = false)
class BookControllerWriteTest {

    @Inject
    WriteClient client;

    @Inject
    AuthorRepository authorRepository;

    @Test
    void testCreateAndUpdate() {
        Author author = Mono.from(authorRepository.save(new Author("Agatha Christie"))).block();
        Long id = null;
        try {
            id = client.create(new Book("Curtain", 200, author)).getId();
            assertNotNull(id);

            client.update(id, new Book("Nemesis", 250, author)); // The path has the only ID

            assertEquals("Nemesis", client.show(id).getTitle());
        } finally {
            try {
                if (id != null) {
                    client.delete(id);
                }
            } finally {
                Mono.from(authorRepository.deleteById(author.getId())).block();
            }
        }
    }

    @Client("/books")
    interface WriteClient {
        @Post
        Book create(Book book);

        @Get("/{id}")
        Book show(Long id);

        @Put("/{id}")
        Book update(Long id, Book book);

        @Delete("/{id}")
        void delete(Long id);
    }
}
