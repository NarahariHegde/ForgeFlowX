package io.forgeflow.notification.domain;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A work order booked for a day and not yet started. */
public record ScheduledWork(UUID workOrderId, @Nullable UUID recommendationId, String machineId,
                            @Nullable String assignee, LocalDate scheduledFor) {
}
