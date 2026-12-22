package io.forgeflow.maintenance.domain;

public enum WorkOrderStatus {
    OPEN, SCHEDULED, IN_PROGRESS, COMPLETED, CANCELLED;

    public boolean isClosed() {
        return this == COMPLETED || this == CANCELLED;
    }
}
