package io.forgeflow.machinehealth.domain;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** One scored window of a machine, as kept for its score trend. */
public record ScorePoint(
        Instant windowEnd,
        double score,
        double threshold,
        AlertState alertState,
        @Nullable String modelVersion,
        @Nullable String baseline) {
}
