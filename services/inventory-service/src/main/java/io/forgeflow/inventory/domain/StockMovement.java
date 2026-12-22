package io.forgeflow.inventory.domain;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One line of the stock ledger: what changed, by how much, and the balances afterwards. */
public record StockMovement(
        long id,
        String partNumber,
        MovementKind kind,
        long quantity,
        long onHandAfter,
        long reservedAfter,
        @Nullable UUID workOrderId,
        @Nullable String note,
        String actor,
        Instant occurredAt) {
}
