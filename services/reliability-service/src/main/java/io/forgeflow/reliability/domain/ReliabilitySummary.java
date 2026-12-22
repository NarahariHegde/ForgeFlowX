package io.forgeflow.reliability.domain;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Fleet maintenance KPIs for a period. Counts are of milestones that fall in the period;
 * {@code openWork} and {@code overdueNow} describe the present. Hours are rounded to 0.1,
 * rates are 0..1; both are null when there is nothing to measure.
 */
public record ReliabilitySummary(
        int periodDays,
        LocalDate from,
        LocalDate to,
        long alarms,
        long decided,
        long approved,
        long rejected,
        @Nullable Double approvalRate,
        long completed,
        long cancelled,
        long openWork,
        long overdueNow,
        @Nullable Double meanHoursToDecision,
        @Nullable Double medianHoursToDecision,
        @Nullable Double meanHoursToRepair,
        @Nullable Double meanHoursAlarmToFixed,
        @Nullable Double onTimeRate) {
}
