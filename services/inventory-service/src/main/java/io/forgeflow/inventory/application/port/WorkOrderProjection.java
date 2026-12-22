package io.forgeflow.inventory.application.port;

import io.forgeflow.inventory.domain.WorkOrderRef;
import java.util.Optional;
import java.util.UUID;

/** Local copy of the work orders maintenance publishes. */
public interface WorkOrderProjection {

    /** Stores the work order unless a newer version is already known (events may arrive out of order). */
    void upsert(WorkOrderRef workOrder);

    /** Reads the work order and locks its row, so reservations and its closing do not interleave. */
    Optional<WorkOrderRef> lock(UUID id);
}
