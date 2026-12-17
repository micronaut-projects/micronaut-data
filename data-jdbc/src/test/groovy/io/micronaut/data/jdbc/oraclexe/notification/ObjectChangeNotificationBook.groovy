package io.micronaut.data.jdbc.oraclexe.notification

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.Transient
import io.micronaut.data.annotation.event.PostLoad

@MappedEntity("object_change_notification_book")
class ObjectChangeNotificationBook {
    @Id
    @GeneratedValue
    Long id

    String title

    @Transient
    String loadedTitle

    @PostLoad
    void postLoad() {
        loadedTitle = title
    }
}
