package io.forgeflow.reliability.domain;

import java.time.LocalDate;

/** Alarms raised and work completed on one UTC day. */
public record DailyCount(LocalDate day, long alarms, long completed) {
}
