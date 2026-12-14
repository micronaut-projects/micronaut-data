package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.persistence.Embeddable;

import java.io.Serial;
import java.io.Serializable;

/**
 * A composite id declaring a static field next to its persistent fields.
 */
@Embeddable
@Serdeable
public record WarehouseId(
    Long regionId,
    Long siteId
) implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
}
