package io.forgeflow.reliability.domain;

import org.jspecify.annotations.Nullable;

/** {@code scheduled} and {@code inProgress} are the technician's current load. */
public record TechnicianPerformance(
        String assignee,
        long scheduled,
        long inProgress,
        long completed,
        @Nullable Double meanHoursToRepair,
        @Nullable Double onTimeRate) {
}
