package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

/**
 * An entity with two {@code @Id} properties, exposed by {@link LockerView} through one embedded id.
 */
@MappedEntity(value = "TBL_LOCKER", alias = "lk")
public record Locker(
    @Id
    Long rowNo,
    @Id
    Long slotNo,
    String label
) {
}
