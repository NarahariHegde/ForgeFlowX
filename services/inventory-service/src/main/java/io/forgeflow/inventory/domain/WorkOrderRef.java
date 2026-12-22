package io.forgeflow.inventory.domain;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What this service knows about a maintenance work order, from its event stream. */
public record WorkOrderRef(
        UUID id,
        @Nullable UUID recommendationId,
        @Nullable String machineId,
        String status,
        @Nullable String updatedBy,
        Instant updatedAt,
        long version) {

    private static final Set<String> ACTIVE = Set.of("OPEN", "SCHEDULED", "IN_PROGRESS");

    public static final String COMPLETED = "COMPLETED";
    public static final String CANCELLED = "CANCELLED";

    /** Parts may be reserved for it. */
    public boolean isActive() {
        return ACTIVE.contains(status);
    }
}
