package example

import io.micronaut.context.annotation.Factory
import io.micronaut.data.event.listeners.{PostPersistEventListener, PrePersistEventListener}
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory

@Factory
class BookListeners:

  private val log = LoggerFactory.getLogger(classOf[BookListeners])

  @Singleton
  def beforeBookPersist(): PrePersistEventListener[Book] = // <1>
    book =>
      log.debug("Inserting book: {}", book.title)
      true // <2>

  @Singleton
  def afterBookPersist(): PostPersistEventListener[Book] = // <3>
    book => log.debug("Book inserted: {}", book.title)
