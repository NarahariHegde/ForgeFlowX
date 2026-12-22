package io.forgeflow.maintenance.application.port;

import io.forgeflow.maintenance.domain.WorkOrder;

/** Outbound port, called inside the transaction that changed the work order. */
public interface WorkOrderEvents {

    void publish(String eventType, WorkOrder workOrder);
}
