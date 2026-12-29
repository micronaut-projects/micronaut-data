package example

import jakarta.inject.Singleton
import jakarta.transaction.Transactional
import reactor.core.publisher.Mono

import java.util

@Singleton
class AuthorService(authorRepository: AuthorRepository, bookRepository: BookRepository): // <1>

  @Transactional // <2>
  def setupData(): Mono[Void] =
    Mono.from(authorRepository.save(Author(0, "Stephen King")))
      .flatMapMany(author =>
        bookRepository.saveAll(util.List.of(
          Book(0, "The Stand", 1000, author),
          Book(0, "The Shining", 400, author)
        ))
      )
      .`then`(Mono.from(authorRepository.save(Author(0, "James Patterson"))))
      .flatMapMany(author => bookRepository.save(Book(0, "Along Came a Spider", 300, author)))
      .`then`()
