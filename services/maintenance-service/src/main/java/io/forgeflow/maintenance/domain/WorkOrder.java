package io.forgeflow.maintenance.domain;

import io.forgeflow.maintenance.domain.WorkOrderCommand.Cancel;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Complete;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Schedule;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Start;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Aggregate: a job to inspect or repair a machine, born from an approved recommendation.
 *
 * <pre>
 * OPEN ──schedule──► SCHEDULED ──start──► IN_PROGRESS ──complete──► COMPLETED
 *   │                 │  ▲ reschedule          │
 *   └────cancel───────┴────────cancel──────────┴──────────────────► CANCELLED
 * </pre>
 */
public record WorkOrder(
        UUID id,
        UUID recommendationId,
        String machineId,
        String facilityId,
        String summary,
        Priority priority,
        String priorityBasis,
        WorkOrderStatus status,
        String approvedBy,
        @Nullable String assignee,
        @Nullable LocalDate scheduledFor,
        @Nullable String closingNote,
        Instant createdAt,
        Instant updatedAt,
        String updatedBy,
        long version) {

    public static final String INTAKE_ACTOR = "system:recommendation-intake";

    public static WorkOrder open(UUID id, UUID recommendationId, String machineId, String facilityId,
                                 String summary, String approvedBy, PriorityPolicy.Assessment priority,
                                 Instant now) {
        return new WorkOrder(id, recommendationId, machineId, facilityId, summary, priority.priority(),
                priority.basis(), WorkOrderStatus.OPEN, approvedBy, null, null, null, now, now, INTAKE_ACTOR, 0);
    }

    /** The state machine. Returns the next state or rejects the command with IllegalStateException. */
    public WorkOrder apply(WorkOrderCommand command, String actor, Instant now) {
        return switch (command) {
            case Schedule s -> {
                require(status == WorkOrderStatus.OPEN || status == WorkOrderStatus.SCHEDULED, "scheduled");
                if (s.scheduledFor().isBefore(LocalDate.ofInstant(now, ZoneOffset.UTC))) {
                    throw new IllegalArgumentException("a work order cannot be scheduled in the past");
                }
                yield next(WorkOrderStatus.SCHEDULED, s.assignee(), s.scheduledFor(), null, actor, now);
            }
            case Start _ -> {
                require(status == WorkOrderStatus.SCHEDULED, "started");
                yield next(WorkOrderStatus.IN_PROGRESS, assignee, scheduledFor, null, actor, now);
            }
            case Complete c -> {
                require(status == WorkOrderStatus.IN_PROGRESS, "completed");
                yield next(WorkOrderStatus.COMPLETED, assignee, scheduledFor, c.note(), actor, now);
            }
            case Cancel c -> {
                require(!status.isClosed(), "cancelled");
                yield next(WorkOrderStatus.CANCELLED, assignee, scheduledFor, c.reason(), actor, now);
            }
        };
    }

    private void require(boolean allowed, String action) {
        if (!allowed) {
            throw new IllegalStateException("work order " + id + " is " + status + " and cannot be " + action);
        }
    }

    private WorkOrder next(WorkOrderStatus newStatus, @Nullable String newAssignee, @Nullable LocalDate newDate,
                           @Nullable String note, String actor, Instant now) {
        return new WorkOrder(id, recommendationId, machineId, facilityId, summary, priority, priorityBasis,
                newStatus, approvedBy, newAssignee, newDate, note, createdAt, now, actor, version);
    }
}
