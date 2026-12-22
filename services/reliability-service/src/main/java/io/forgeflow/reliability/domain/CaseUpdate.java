package io.forgeflow.reliability.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What one event says about a case. Fields the event does not carry are null and never
 * erase what is already known.
 *
 * @param at when the change happened (the event time); orders updates that disagree
 */
public record CaseUpdate(
        UUID recommendationId,
        String machineId,
        @Nullable String facilityId,
        Source source,
        Instant at,
        String status,
        @Nullable Instant alarmAt,
        @Nullable String decision,
        @Nullable String decidedBy,
        @Nullable Instant decidedAt,
        @Nullable UUID workOrderId,
        @Nullable String priority,
        @Nullable String assignee,
        @Nullable LocalDate scheduledFor,
        Milestone milestone) {

    public enum Source { RECOMMENDATION, WORK_ORDER }

    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    public CaseUpdate {
        Objects.requireNonNull(recommendationId, "recommendationId");
        if (machineId == null || machineId.isBlank()) {
            throw new IllegalArgumentException("a case update needs a machine id");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("a case update needs a status");
        }
        if (decision != null && !APPROVED.equals(decision) && !REJECTED.equals(decision)) {
            throw new IllegalArgumentException("unknown decision " + decision);
        }
    }

    public static CaseUpdate recommendation(UUID recommendationId, String machineId, @Nullable String facilityId,
                                            Instant at, String status, @Nullable Instant alarmAt,
                                            @Nullable String decision, @Nullable String decidedBy,
                                            @Nullable Instant decidedAt) {
        return new CaseUpdate(recommendationId, machineId, facilityId, Source.RECOMMENDATION, at, status,
                alarmAt, decision, decidedBy, decidedAt, null, null, null, null, Milestone.NONE);
    }

    public static CaseUpdate workOrder(UUID recommendationId, String machineId, @Nullable String facilityId,
                                       Instant at, String status, UUID workOrderId, @Nullable String priority,
                                       @Nullable String assignee, @Nullable LocalDate scheduledFor,
                                       Milestone milestone) {
        return new CaseUpdate(recommendationId, machineId, facilityId, Source.WORK_ORDER, at, status,
                null, null, null, null, workOrderId, priority, assignee, scheduledFor, milestone);
    }
}
