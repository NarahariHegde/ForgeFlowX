package io.forgeflow.inventory.application;

import io.forgeflow.inventory.application.port.PartEvents;
import io.forgeflow.inventory.application.port.PartRepository;
import io.forgeflow.inventory.application.port.StockLedger;
import io.forgeflow.inventory.domain.MovementKind;
import io.forgeflow.inventory.domain.Part;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The one way stock changes are written: the part, a ledger line and the events, all in the
 * caller's transaction. The caller must hold the part's row lock.
 */
@Component
class StockBook {

    private final PartRepository parts;
    private final StockLedger ledger;
    private final PartEvents events;

    StockBook(PartRepository parts, StockLedger ledger, PartEvents events) {
        this.parts = parts;
        this.ledger = ledger;
        this.events = events;
    }

    Part book(Part before, Part after, MovementKind kind, long quantity, @Nullable UUID workOrderId,
              @Nullable String note) {
        Part saved = parts.update(after);
        ledger.append(kind, saved, quantity, workOrderId, note, saved.updatedBy(), saved.updatedAt());
        events.publish(PartEvents.STOCK_CHANGED, saved);
        announceThreshold(before, saved);
        return saved;
    }

    /** Tells the world when a part crosses its reorder point, in either direction, exactly once. */
    void announceThreshold(Part before, Part after) {
        if (!before.lowStock() && after.lowStock()) {
            events.publish(PartEvents.LOW_STOCK, after);
        } else if (before.lowStock() && !after.lowStock()) {
            events.publish(PartEvents.RESTOCKED, after);
        }
    }
}
