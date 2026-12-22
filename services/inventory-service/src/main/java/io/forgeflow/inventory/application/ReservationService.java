package io.forgeflow.inventory.application;

import io.forgeflow.inventory.application.port.PartRepository;
import io.forgeflow.inventory.application.port.ReservationRepository;
import io.forgeflow.inventory.application.port.WorkOrderProjection;
import io.forgeflow.inventory.domain.MovementKind;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.inventory.domain.Reservation;
import io.forgeflow.inventory.domain.ReservationLine;
import io.forgeflow.inventory.domain.WorkOrderRef;
import io.forgeflow.platform.web.ConflictException;
import io.forgeflow.platform.web.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Parts promised to work orders. Lock order everywhere: work order, then reservations, then parts
 * (by part number), so concurrent requests and events cannot deadlock or oversell.
 */
@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);
    static final String MAINTENANCE_ACTOR = "system:maintenance";

    private final ReservationRepository reservations;
    private final WorkOrderProjection workOrders;
    private final PartRepository parts;
    private final StockBook book;
    private final Clock clock;

    ReservationService(ReservationRepository reservations, WorkOrderProjection workOrders, PartRepository parts,
                       StockBook book, Clock clock) {
        this.reservations = reservations;
        this.workOrders = workOrders;
        this.parts = parts;
        this.book = book;
        this.clock = clock;
    }

    @Transactional
    public ReservationLine reserve(UUID workOrderId, String partNumber, long quantity, String actor) {
        WorkOrderRef workOrder = workOrders.lock(workOrderId).orElseThrow(() -> new NotFoundException(
                "work order " + workOrderId + " is not known yet; try again in a moment"));
        if (!workOrder.isActive()) {
            throw new ConflictException("work order " + workOrderId + " is " + workOrder.status().toLowerCase()
                    + "; parts can no longer be reserved for it");
        }
        Part part = parts.lock(partNumber).orElseThrow(() -> PartService.notFound(partNumber));
        Instant now = clock.instant();
        Part saved = book.book(part, part.reserve(quantity, actor, now), MovementKind.RESERVED, quantity,
                workOrderId, null);
        Reservation reservation = Reservation.open(workOrderId, partNumber, quantity, actor, now);
        reservations.insert(reservation);
        return line(reservation, saved);
    }

    /** Gives reserved parts back to the shelf. */
    @Transactional
    public void release(UUID reservationId, String actor) {
        Reservation reservation = reservations.lock(reservationId)
                .orElseThrow(() -> new NotFoundException("no reservation " + reservationId));
        close(reservation, false, actor);
    }

    @Transactional(readOnly = true)
    public List<ReservationLine> forWorkOrder(UUID workOrderId) {
        return reservations.findByWorkOrder(workOrderId);
    }

    /**
     * Applies a work-order event. Idempotent: a redelivered completion finds no open reservations.
     * Completed work consumed its parts; cancelled work gives them back.
     */
    @Transactional
    public void onWorkOrder(WorkOrderRef event) {
        workOrders.upsert(event);
        boolean completed = WorkOrderRef.COMPLETED.equals(event.status());
        if (!completed && !WorkOrderRef.CANCELLED.equals(event.status())) {
            return;
        }
        String actor = event.updatedBy() == null || event.updatedBy().isBlank() ? MAINTENANCE_ACTOR
                : event.updatedBy();
        List<Reservation> open = reservations.lockOpen(event.id());
        for (Reservation reservation : open) {
            close(reservation, completed, actor);
        }
        if (!open.isEmpty()) {
            log.info("work order {} {}: {} reservation(s) {}", event.id(), event.status().toLowerCase(),
                    open.size(), completed ? "consumed" : "released");
        }
    }

    private void close(Reservation reservation, boolean consumed, String actor) {
        Instant now = clock.instant();
        Reservation closed = consumed ? reservation.consumed(actor, now) : reservation.released(actor, now);
        Part part = parts.lock(reservation.partNumber())
                .orElseThrow(() -> PartService.notFound(reservation.partNumber()));
        Part after = consumed ? part.consume(reservation.quantity(), actor, now)
                : part.release(reservation.quantity(), actor, now);
        book.book(part, after, consumed ? MovementKind.CONSUMED : MovementKind.RELEASED, reservation.quantity(),
                reservation.workOrderId(), null);
        reservations.close(closed);
    }

    private static ReservationLine line(Reservation r, Part part) {
        return new ReservationLine(r.id(), r.workOrderId(), r.partNumber(), part.name(), part.unit(), r.quantity(),
                r.status(), r.reservedBy(), r.reservedAt(), r.closedAt(), r.closedBy());
    }
}
