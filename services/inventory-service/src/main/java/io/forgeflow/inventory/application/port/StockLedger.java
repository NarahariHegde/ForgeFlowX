package io.forgeflow.inventory.application.port;

import io.forgeflow.inventory.domain.MovementKind;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.inventory.domain.StockMovement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Append-only record of every stock change. */
public interface StockLedger {

    void append(MovementKind kind, Part after, long quantity, @Nullable UUID workOrderId, @Nullable String note,
                String actor, Instant at);

    /** Newest first. */
    List<StockMovement> recent(String partNumber, int limit);
}
