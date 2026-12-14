package io.micronaut.data.neo4j.features;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.graph.annotation.Node;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.sql.Time;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZonedDateTime;
import java.util.UUID;

@Node
public record RichTypeRecord(
    @Id String id,
    @Nullable Instant instantVal,
    @Nullable LocalDate localDateVal,
    @Nullable LocalDateTime localDateTimeVal,
    @Nullable ZonedDateTime zonedDateTimeVal,
    @Nullable OffsetDateTime offsetDateTimeVal,
    @Nullable Duration durationVal,
    @Nullable Period periodVal,
    @Nullable BigDecimal decimalVal,
    @Nullable UUID uuidVal,
    byte @Nullable [] bytesVal,
    @Nullable Time sqlTimeVal,
    @Nullable Status statusVal,
    @Nullable String nullableNote
) {
    public enum Status {
        ACTIVE,
        ARCHIVED
    }
}
