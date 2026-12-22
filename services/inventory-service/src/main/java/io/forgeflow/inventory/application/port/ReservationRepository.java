package io.forgeflow.inventory.application.port;

import io.forgeflow.inventory.domain.Reservation;
import io.forgeflow.inventory.domain.ReservationLine;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReservationRepository {

    void insert(Reservation reservation);

    /** Reads the reservation and locks its row until the transaction ends. */
    Optional<Reservation> lock(UUID id);

    /** Open reservations of a work order, locked, ordered by part number (a stable lock order). */
    List<Reservation> lockOpen(UUID workOrderId);

    void close(Reservation reservation);

    /** Oldest first. */
    List<ReservationLine> findByWorkOrder(UUID workOrderId);
}
