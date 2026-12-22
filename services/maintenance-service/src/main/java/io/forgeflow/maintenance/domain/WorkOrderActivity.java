package io.forgeflow.maintenance.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One step in the life of a work order: what happened, who did it and when.
 *
 * Recorded in the same transaction as the change itself, so the history and the current
 * state cannot disagree. The work order row holds only the latest state; this is the
 * audit trail people read as a timeline.
 *
 * @param sequence the work order's version after the step; the opening is 0
 */
public record WorkOrderActivity(
        UUID workOrderId,
        long sequence,
        Kind kind,
        WorkOrderStatus status,
        String actor,
        Instant occurredAt,
        @Nullable String assignee,
        @Nullable LocalDate scheduledFor,
        @Nullable String note) {

    public enum Kind {
        OPENED, SCHEDULED, RESCHEDULED, STARTED, COMPLETED, CANCELLED
    }

    public static WorkOrderActivity opened(WorkOrder workOrder) {
        return new WorkOrderActivity(workOrder.id(), workOrder.version(), Kind.OPENED, workOrder.status(),
                workOrder.updatedBy(), workOrder.createdAt(), null, null, null);
    }

    /**
     * @param before the state the command was applied to
     * @param after  the stored result of the command, with its version advanced
     */
    public static WorkOrderActivity of(WorkOrder before, WorkOrderCommand command, WorkOrder after) {
        Kind kind = switch (command) {
            case WorkOrderCommand.Schedule _ ->
                    before.status() == WorkOrderStatus.SCHEDULED ? Kind.RESCHEDULED : Kind.SCHEDULED;
            case WorkOrderCommand.Start _ -> Kind.STARTED;
            case WorkOrderCommand.Complete _ -> Kind.COMPLETED;
            case WorkOrderCommand.Cancel _ -> Kind.CANCELLED;
        };
        return new WorkOrderActivity(after.id(), after.version(), kind, after.status(), after.updatedBy(),
                after.updatedAt(), after.assignee(), after.scheduledFor(), after.closingNote());
    }
}
