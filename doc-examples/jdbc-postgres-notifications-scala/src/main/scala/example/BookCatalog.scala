package example

import io.micronaut.context.event.StartupEvent
import io.micronaut.core.annotation.Order
import io.micronaut.core.order.Ordered
import io.micronaut.data.annotation.ChangeListener
import io.micronaut.data.jdbc.annotation.PostgresChangeNotification
import io.micronaut.data.jdbc.notification.postgres.PostgresChangeEventMetadata
import io.micronaut.data.notification.{ChangeEvent, ChangeOperation}
import io.micronaut.runtime.event.annotation.EventListener
import jakarta.inject.Singleton

import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

// tag::listener[]
@Singleton
class BookCatalog(repository: BookRepository):

  // end::listener[]
  @volatile private var books = TrieMap.empty[Long, Book]
  @volatile private var cacheEnabled = true

  @EventListener
  @Order(Ordered.LOWEST_PRECEDENCE)
  def loadInitialState(event: StartupEvent): Unit = refresh()

  // tag::listener[]
  @ChangeListener
  @PostgresChangeNotification(channel = "book_changes") // <1>
  // tag::events[]
  def changed(event: ChangeEvent[Book]): Unit =
    // Handle the change.
    // end::listener[]
    if cacheEnabled then
      event.operation match
        case ChangeOperation.INSERT =>
          event.entity.ifPresent(book => books.put(book.id, book))
        case ChangeOperation.UPDATE =>
          // An UPDATE can change the primary key.
          books.remove(oldId(event))
          event.entity.ifPresent(book => books.put(book.id, book))
        case ChangeOperation.DELETE =>
          books.remove(oldId(event))
        case ChangeOperation.INVALIDATE =>
          refresh() // <1>
        case ChangeOperation.TERMINATED =>
          cacheEnabled = false // <2>
          books.clear()

  private def oldId(event: ChangeEvent[Book]): Long =
    event.metadata(classOf[PostgresChangeEventMetadata]).orElseThrow().oldKeys.get("id").toLong
  // end::events[]

  def find(id: Long): Option[Book] =
    if cacheEnabled then books.get(id) else repository.findById(id).toScala

  private def refresh(): Unit =
    if cacheEnabled then books = TrieMap.from(repository.findAll().asScala.map(book => book.id -> book))
