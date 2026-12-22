package io.forgeflow.reliability.domain;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * @param repairHours time spent repairing (started to completed) on work completed in the period
 * @param meanHoursBetweenAlarms spacing of the period's alarms; null with fewer than two
 * @param lastAlarmAt the machine's most recent alarm, in or before the period
 */
public record MachineReliability(
        String machineId,
        String facilityId,
        long alarms,
        long completed,
        double repairHours,
        @Nullable Double meanHoursBetweenAlarms,
        @Nullable Instant lastAlarmAt) {
}
