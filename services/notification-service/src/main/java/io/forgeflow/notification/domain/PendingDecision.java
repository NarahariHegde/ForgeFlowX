package io.forgeflow.notification.domain;

import java.time.Instant;
import java.util.UUID;

/** A recommendation still waiting for a planner's decision. */
public record PendingDecision(UUID id, String machineId, Instant createdAt) {
}
