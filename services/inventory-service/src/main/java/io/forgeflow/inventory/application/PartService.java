package io.forgeflow.inventory.application;

import io.forgeflow.inventory.application.port.PartEvents;
import io.forgeflow.inventory.application.port.PartRepository;
import io.forgeflow.inventory.application.port.StockLedger;
import io.forgeflow.inventory.domain.MovementKind;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.inventory.domain.StockMovement;
import io.forgeflow.platform.web.ConflictException;
import io.forgeflow.platform.web.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The parts catalogue and the storekeeper's stock operations. */
@Service
public class PartService {

    private static final Logger log = LoggerFactory.getLogger(PartService.class);

    private final PartRepository parts;
    private final StockLedger ledger;
    private final PartEvents events;
    private final StockBook book;
    private final Clock clock;

    PartService(PartRepository parts, StockLedger ledger, PartEvents events, StockBook book, Clock clock) {
        this.parts = parts;
        this.ledger = ledger;
        this.events = events;
        this.book = book;
        this.clock = clock;
    }

    @Transactional
    public Part create(String partNumber, Part.Description description, long initialOnHand, String actor) {
        Instant now = clock.instant();
        Part part = Part.create(partNumber, description, initialOnHand, actor, now);
        if (!parts.insertIfAbsent(part)) {
            throw new ConflictException("part " + partNumber + " already exists");
        }
        if (initialOnHand > 0) {
            ledger.append(MovementKind.RECEIVED, part, initialOnHand, null, "initial stock", actor, now);
        }
        events.publish(PartEvents.CREATED, part);
        if (part.lowStock()) {
            events.publish(PartEvents.LOW_STOCK, part);
        }
        log.info("part {} created by {} with {} {}", partNumber, actor, initialOnHand, part.unit());
        return part;
    }

    /** @param expectedVersion the version the caller last read; a stale one is refused */
    @Transactional
    public Part describe(String partNumber, Part.Description description, long expectedVersion, String actor) {
        Part current = locked(partNumber);
        if (current.version() != expectedVersion) {
            throw new ConflictException("part " + partNumber + " is at version " + current.version()
                    + ", not " + expectedVersion + "; reload it");
        }
        Part saved = parts.update(current.describedAs(description, actor, clock.instant()));
        events.publish(PartEvents.UPDATED, saved);
        book.announceThreshold(current, saved);
        return saved;
    }

    @Transactional
    public Part receive(String partNumber, long quantity, @Nullable String note, String actor) {
        Part current = locked(partNumber);
        return book.book(current, current.received(quantity, actor, clock.instant()), MovementKind.RECEIVED,
                quantity, null, note);
    }

    @Transactional
    public Part adjust(String partNumber, long countedOnHand, String note, String actor) {
        Part current = locked(partNumber);
        Part counted = current.counted(countedOnHand, actor, clock.instant());
        return book.book(current, counted, MovementKind.ADJUSTED, Math.abs(countedOnHand - current.onHand()),
                null, note);
    }

    @Transactional(readOnly = true)
    public Part get(String partNumber) {
        return parts.find(partNumber).orElseThrow(() -> notFound(partNumber));
    }

    @Transactional(readOnly = true)
    public List<Part> search(@Nullable String query, boolean lowStockOnly, int limit) {
        return parts.search(query == null || query.isBlank() ? null : query.strip(), lowStockOnly, limit);
    }

    @Transactional(readOnly = true)
    public List<StockMovement> movements(String partNumber, int limit) {
        get(partNumber);
        return ledger.recent(partNumber, limit);
    }

    private Part locked(String partNumber) {
        return parts.lock(partNumber).orElseThrow(() -> notFound(partNumber));
    }

    static NotFoundException notFound(String partNumber) {
        return new NotFoundException("no part with number " + partNumber);
    }
}
