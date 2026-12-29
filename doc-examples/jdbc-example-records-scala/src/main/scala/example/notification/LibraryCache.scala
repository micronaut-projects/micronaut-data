package example.notification

import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.ChangeListener
import io.micronaut.data.jdbc.annotation.OracleChangeNotification
import io.micronaut.data.jdbc.notification.oracle.OracleChangeEventMetadata
import io.micronaut.data.notification.{ChangeEvent, ChangeOperation}
import jakarta.annotation.PostConstruct
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory

import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters.*

@Requires(property = "query-notification.object.enabled")
// tag::listener[]
@Singleton
class LibraryCache(repository: LibraryRepository):

  // end::listener[]
  private val log = LoggerFactory.getLogger(classOf[LibraryCache])
  @volatile private var libraries = TrieMap.empty[Long, Library]
  @volatile private var cacheEnabled = true

  @PostConstruct
  def initialize(): Unit = refreshCache()

  def find(name: String): Option[Library] =
    val currentLibraries = if cacheEnabled then libraries.values else repository.findAll().asScala
    currentLibraries.find(_.name == name)

  // tag::listener[]
  // tag::listener-signature[]
  @ChangeListener // <1>
  // end::listener-signature[]
  @OracleChangeNotification // <2>
  // tag::events[]
  // tag::listener-signature[]
  def onLibraryChanged(event: ChangeEvent[Library]): Unit =
    // Handle the change.
    // end::listener-signature[]
    // end::listener[]
    if cacheEnabled then
      event.metadata(classOf[OracleChangeEventMetadata]) // <1>
        .ifPresent(metadata => log.debug("Changed library table: {}, ROWID: {}", metadata.table, metadata.rowId))
      event.operation match
        case ChangeOperation.INSERT | ChangeOperation.UPDATE =>
          event.entity.ifPresent(library => libraries.put(library.id, library)) // <2>
        case ChangeOperation.DELETE | ChangeOperation.INVALIDATE =>
          refreshCache() // <3>
        case ChangeOperation.TERMINATED =>
          cacheEnabled = false // <4>
          libraries.clear()
  // end::events[]

  private def refreshCache(): Unit =
    libraries = TrieMap.from(repository.findAll().asScala.map(library => library.id -> library))
