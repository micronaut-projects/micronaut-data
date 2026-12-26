package example

import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Put
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import reactor.core.publisher.Mono
import spock.lang.Specification

@MicronautTest(transactional = false)
class BookControllerWriteSpec extends Specification {

    @Inject WriteClient client
    @Inject AuthorRepository authorRepository

    void "test create and update"() {
        given:
        Author author = Mono.from(authorRepository.save(new Author("Agatha Christie"))).block()

        when:
        Long id = client.create(new Book("Curtain", 200, author)).id

        then:
        id

        when: "the path has the only ID"
        client.update(id, new Book("Nemesis", 250, author))

        then:
        client.show(id).title == "Nemesis"

        cleanup:
        try {
            if (id) {
                client.delete(id)
            }
        } finally {
            Mono.from(authorRepository.deleteById(author.id)).block()
        }
    }

    @Client("/books")
    static interface WriteClient {
        @Post
        Book create(Book book)

        @Get("/{id}")
        Book show(Long id)

        @Put("/{id}")
        Book update(Long id, Book book)

        @Delete("/{id}")
        void delete(Long id)
    }
}
