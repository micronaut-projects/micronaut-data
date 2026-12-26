package example.notification

import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.ChangeListener
import io.micronaut.data.jdbc.annotation.OracleChangeNotification
import io.micronaut.data.notification.{ChangeEvent, ChangeOperation}
import jakarta.annotation.PostConstruct
import jakarta.inject.Singleton

import scala.collection.concurrent.TrieMap

@Singleton
@Requires(property = "query-notification.query.enabled")
class LibraryNameCache(repository: LibraryRepository):

  @volatile private var libraryNames = TrieMap.empty[Long, String]
  @volatile private var cacheEnabled = true

  @PostConstruct
  def initialize(): Unit = refreshCache()

  def contains(name: String): Boolean =
    if cacheEnabled then libraryNames.values.exists(_ == name)
    else repository.findByCapacityGreaterThanEquals(10000).exists(_.name == name)

  // tag::query[]
  @ChangeListener
  @OracleChangeNotification(
    select = "id, name", // <1>
    where = "capacity >= 10000", // <2>
    properties = Array(
      new OracleChangeNotification.Property(
        name = "DCN_QUERY_CHANGE_NOTIFICATION",
        value = "true" // <3>
      )
    )
  )
  def onLibraryChanged(event: ChangeEvent[Library]): Unit =
    if cacheEnabled then
      event.operation match
        case ChangeOperation.INSERT | ChangeOperation.UPDATE =>
          event.entity.ifPresent { library =>
            if library.capacity >= 10000 then libraryNames.put(library.id, library.name)
            else libraryNames.remove(library.id)
          }
        case ChangeOperation.DELETE | ChangeOperation.INVALIDATE =>
          refreshCache()
        case ChangeOperation.TERMINATED =>
          cacheEnabled = false
          libraryNames.clear()
  // end::query[]

  private def refreshCache(): Unit =
    libraryNames = TrieMap.from(
      repository.findByCapacityGreaterThanEquals(10000).map(library => library.id -> library.name)
    )
