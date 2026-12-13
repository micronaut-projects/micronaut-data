package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.EmbeddedId;
import io.micronaut.data.annotation.JsonView;

/**
 * A view exposing the two {@code @Id} properties of {@link Locker} through one embedded id.
 */
@JsonView(entity = Locker.class, alias = "lkv")
public record LockerView(
    @EmbeddedId
    LockerId id,
    String label
) {
}
