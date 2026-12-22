package io.forgeflow.machinehealth.domain;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What the platform currently believes about a machine, and why. */
public record MachineHealth(
        String machineId,
        String facilityId,
        HealthStatus status,
        AssessmentSource source,
        String reason,
        @Nullable Instant assessedAt,
        @Nullable Double score,
        @Nullable Double threshold,
        @Nullable String modelVersion,
        List<Contributor> topContributors) {

    public static MachineHealth unknown(String machineId, String facilityId, String reason) {
        return new MachineHealth(machineId, facilityId, HealthStatus.UNKNOWN, AssessmentSource.NONE, reason,
                null, null, null, null, List.of());
    }
}
