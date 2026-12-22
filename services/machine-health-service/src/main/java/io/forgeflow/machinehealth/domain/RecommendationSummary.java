package io.forgeflow.machinehealth.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * How many recommendations are in which state, counted over all of them.
 *
 * @param byStatus           every status, also those with none (0)
 * @param oldestPendingSince when the longest-waiting undecided recommendation was opened; null when none waits
 */
public record RecommendationSummary(Map<RecommendationStatus, Long> byStatus, @Nullable Instant oldestPendingSince) {

    public RecommendationSummary {
        EnumMap<RecommendationStatus, Long> all = new EnumMap<>(RecommendationStatus.class);
        for (RecommendationStatus status : RecommendationStatus.values()) {
            all.put(status, byStatus.getOrDefault(status, 0L));
        }
        byStatus = Collections.unmodifiableMap(all);
    }
}
