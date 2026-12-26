from typing import Annotated

from jakarta.inject import Inject
from micronaut.http.annotation import Delete, Get, Post, Put
from micronaut.http.client.annotation import Client
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test
from reactor.core.publisher import Mono

from example.Author import Author
from example.AuthorRepository import AuthorRepository
from example.Book import Book


@Client("/books")
class WriteClient:
    @Post
    def create(self, book: Book) -> Book: ...

    @Get("/{id}")
    def show(self, id: int) -> Book: ...

    @Put("/{id}")
    def update(self, id: int, book: Book) -> Book: ...

    @Delete("/{id}")
    def delete(self, id: int) -> None: ...


@MicronautTest(transactional=False)
class BookControllerWriteTest:

    client: Annotated[WriteClient, Inject]
    authorRepository: Annotated[AuthorRepository, Inject]

    @Test
    def testCreateAndUpdate(self):
        author = Mono.from_(self.authorRepository.save(Author("Agatha Christie"))).block()
        id = None
        try:
            id = self.client.create(Book("Curtain", 200, author)).id
            assert id is not None

            self.client.update(id, Book("Nemesis", 250, author))  # The path has the only ID

            assert self.client.show(id).title == "Nemesis"
        finally:
            try:
                if id is not None:
                    self.client.delete(id)
            finally:
                Mono.from_(self.authorRepository.deleteById(author.id)).block()
