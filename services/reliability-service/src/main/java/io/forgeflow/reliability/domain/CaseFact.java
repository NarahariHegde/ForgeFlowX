package io.forgeflow.reliability.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Projection of one maintenance case: the alarm (recommendation), its decision and the work
 * order that followed. Built from two event streams that may arrive in any order and more
 * than once, so {@link #merge} is commutative for milestones and idempotent:
 * <ul>
 *   <li>a known value is never replaced by null;</li>
 *   <li>milestones keep their earliest time;</li>
 *   <li>the current state follows the newest event, and once a work order exists the
 *       recommendation no longer drives it.</li>
 * </ul>
 *
 * @param statusAt time of the event that set {@code status}
 * @param updatedAt time of the newest event applied
 */
public record CaseFact(
        UUID recommendationId,
        String machineId,
        String facilityId,
        @Nullable Instant alarmAt,
        @Nullable Instant decidedAt,
        @Nullable String decision,
        @Nullable String decidedBy,
        @Nullable UUID workOrderId,
        @Nullable String priority,
        @Nullable String assignee,
        @Nullable LocalDate scheduledFor,
        @Nullable Instant firstScheduledAt,
        @Nullable Instant startedAt,
        @Nullable Instant completedAt,
        @Nullable Instant cancelledAt,
        String status,
        Instant statusAt,
        Instant updatedAt) {

    public static final String UNKNOWN_FACILITY = "unknown";

    /** The first thing heard about a case. */
    public static CaseFact from(CaseUpdate u) {
        CaseFact empty = new CaseFact(u.recommendationId(), u.machineId(), UNKNOWN_FACILITY,
                null, null, null, null, null, null, null, null, null, null, null, null,
                u.status(), u.at(), u.at());
        return empty.merge(u);
    }

    public CaseFact merge(CaseUpdate u) {
        if (!recommendationId.equals(u.recommendationId())) {
            throw new IllegalArgumentException("update for case " + u.recommendationId()
                    + " applied to case " + recommendationId);
        }
        boolean workOrderUpdate = u.source() == CaseUpdate.Source.WORK_ORDER;
        // A work order's state outranks the recommendation's; among equals the newest event wins.
        boolean drivesState = workOrderUpdate
                ? workOrderId == null || !u.at().isBefore(statusAt)
                : workOrderId == null && !u.at().isBefore(statusAt);
        boolean newestWorkOrderView = workOrderUpdate && drivesState;

        String facility = u.facilityId() == null || u.facilityId().isBlank()
                || UNKNOWN_FACILITY.equals(u.facilityId()) ? facilityId : u.facilityId();
        Instant at = u.at();
        Milestone m = u.milestone();
        return new CaseFact(
                recommendationId,
                machineId,
                facility,
                earliest(alarmAt, u.alarmAt()),
                earliest(decidedAt, u.decidedAt()),
                decision != null ? decision : u.decision(),
                decidedBy != null ? decidedBy : u.decidedBy(),
                workOrderId != null ? workOrderId : u.workOrderId(),
                pick(newestWorkOrderView, priority, u.priority()),
                pick(newestWorkOrderView, assignee, u.assignee()),
                pick(newestWorkOrderView, scheduledFor, u.scheduledFor()),
                m == Milestone.SCHEDULED ? earliest(firstScheduledAt, at) : firstScheduledAt,
                m == Milestone.STARTED ? earliest(startedAt, at) : startedAt,
                m == Milestone.COMPLETED ? earliest(completedAt, at) : completedAt,
                m == Milestone.CANCELLED ? earliest(cancelledAt, at) : cancelledAt,
                drivesState ? u.status() : status,
                drivesState ? at : statusAt,
                at.isAfter(updatedAt) ? at : updatedAt);
    }

    /** The newer view wins when it has a value; an older one only fills a gap. */
    private static <T> @Nullable T pick(boolean newer, @Nullable T current, @Nullable T incoming) {
        if (incoming == null) {
            return current;
        }
        return newer || current == null ? incoming : current;
    }

    private static @Nullable Instant earliest(@Nullable Instant a, @Nullable Instant b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isBefore(b) ? a : b;
    }
}
