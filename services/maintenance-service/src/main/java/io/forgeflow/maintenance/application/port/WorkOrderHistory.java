package io.forgeflow.maintenance.application.port;

import io.forgeflow.maintenance.domain.WorkOrderActivity;
import java.util.List;
import java.util.UUID;

/** Append-only log of work order steps, written inside the transaction that made the step. */
public interface WorkOrderHistory {

    void append(WorkOrderActivity activity);

    /** Oldest first. */
    List<WorkOrderActivity> of(UUID workOrderId);
}
