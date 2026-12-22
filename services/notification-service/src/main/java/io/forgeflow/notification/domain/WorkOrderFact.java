package io.forgeflow.notification.domain;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What this service needs of a work order event. */
public record WorkOrderFact(String eventType, UUID id, @Nullable UUID recommendationId, String machineId,
                            @Nullable String summary, @Nullable String priority, String status,
                            @Nullable String assignee, @Nullable LocalDate scheduledFor,
                            @Nullable String closingNote, @Nullable String updatedBy, long version) {

    public static final String OPENED = "work_order_opened";
    public static final String SCHEDULED = "work_order_scheduled";
    public static final String COMPLETED = "work_order_completed";
    public static final String CANCELLED = "work_order_cancelled";
}
