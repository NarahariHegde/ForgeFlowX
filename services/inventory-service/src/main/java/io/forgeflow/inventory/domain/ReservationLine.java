package io.forgeflow.inventory.domain;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A reservation as shown to people: with the part's name and unit. */
public record ReservationLine(
        UUID id,
        UUID workOrderId,
        String partNumber,
        String partName,
        String unit,
        long quantity,
        ReservationStatus status,
        String reservedBy,
        Instant reservedAt,
        @Nullable Instant closedAt,
        @Nullable String closedBy) {
}
