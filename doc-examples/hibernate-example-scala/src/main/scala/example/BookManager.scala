package example

import example.BookManager.NewBookEvent
import io.micronaut.context.event.ApplicationEventPublisher
import io.micronaut.transaction.annotation.TransactionalEventListener
import jakarta.inject.Singleton
import jakarta.transaction.Transactional

@Singleton
class BookManager(bookRepository: BookRepository, eventPublisher: ApplicationEventPublisher[NewBookEvent]): // <1>

  @Transactional
  def saveBook(title: String, pages: Int): Unit =
    val book = Book(title, pages)
    bookRepository.save(book)
    eventPublisher.publishEvent(NewBookEvent(book)) // <2>

  @TransactionalEventListener
  def onNewBook(event: NewBookEvent): Unit =
    println(s"book = ${event.book}") // <3>

object BookManager:

  class NewBookEvent(val book: Book)
