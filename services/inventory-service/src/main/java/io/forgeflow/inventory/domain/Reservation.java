package io.forgeflow.inventory.domain;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Parts promised to one work order. Ends either consumed (work done) or released (given back). */
public record Reservation(
        UUID id,
        UUID workOrderId,
        String partNumber,
        long quantity,
        ReservationStatus status,
        String reservedBy,
        Instant reservedAt,
        @Nullable Instant closedAt,
        @Nullable String closedBy) {

    public static Reservation open(UUID workOrderId, String partNumber, long quantity, String actor, Instant now) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        return new Reservation(UUID.randomUUID(), workOrderId, partNumber, quantity, ReservationStatus.RESERVED,
                actor, now, null, null);
    }

    public boolean isOpen() {
        return status == ReservationStatus.RESERVED;
    }

    public Reservation consumed(String actor, Instant now) {
        return close(ReservationStatus.CONSUMED, actor, now);
    }

    public Reservation released(String actor, Instant now) {
        return close(ReservationStatus.RELEASED, actor, now);
    }

    private Reservation close(ReservationStatus target, String actor, Instant now) {
        if (!isOpen()) {
            throw new IllegalStateException("reservation " + id + " is already " + status.name().toLowerCase());
        }
        return new Reservation(id, workOrderId, partNumber, quantity, target, reservedBy, reservedAt, now, actor);
    }
}
