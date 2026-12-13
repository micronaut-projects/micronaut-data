package io.micronaut.data.jdbc.oraclexe.jsonview;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.persistence.Embeddable;

/**
 * A view embedded id with scalar fields for the associations of the {@link SupplyId} of {@link Supply}.
 */
@Embeddable
@Serdeable
public record SupplyScalarId(
    Long supplier,
    Long product
) {
}
