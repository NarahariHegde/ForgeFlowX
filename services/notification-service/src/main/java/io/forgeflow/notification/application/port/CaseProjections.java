package io.forgeflow.notification.application.port;

import io.forgeflow.notification.domain.PendingDecision;
import io.forgeflow.notification.domain.ScheduledWork;
import io.forgeflow.notification.domain.WorkOrderFact;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What this service remembers of recommendations and work orders, to chase what is late. */
public interface CaseProjections {

    void recommendationOpened(UUID id, String machineId, @Nullable String facilityId, Instant createdAt);

    /** Remembered even when the opening event was never seen, so a late redelivery cannot reopen it. */
    void recommendationDecided(UUID id, String machineId, @Nullable String facilityId, Instant createdAt);

    /** Applies the change unless a newer version of the work order is already known. */
    void workOrderChanged(WorkOrderFact workOrder);

    List<PendingDecision> undecidedAndNotRemindedSince(Instant cutoff);

    void reminded(UUID recommendationId);

    List<ScheduledWork> scheduledBeforeAndNotFlagged(LocalDate day);

    void flaggedOverdue(UUID workOrderId, LocalDate scheduledFor);
}
