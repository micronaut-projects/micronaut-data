package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.persistence.Embeddable;

/**
 * The embedded id of {@link LockerView} over the two {@code @Id} properties of {@link Locker}.
 */
@Embeddable
@Serdeable
public record LockerId(
    Long rowNo,
    Long slotNo
) {
}
