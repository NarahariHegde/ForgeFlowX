package io.forgeflow.reliability.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** The last {@code days} calendar days (UTC) up to and including {@code to}. */
public record Period(int days, LocalDate from, LocalDate to) {

    public static final int MAX_DAYS = 365;

    public static Period endingOn(LocalDate today, int days) {
        if (days < 1 || days > MAX_DAYS) {
            throw new IllegalArgumentException("days must be between 1 and " + MAX_DAYS);
        }
        return new Period(days, today.minusDays(days - 1L), today);
    }

    /** Inclusive start. */
    public Instant start() {
        return from.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    /** Exclusive end: the start of the day after {@code to}. */
    public Instant end() {
        return to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
