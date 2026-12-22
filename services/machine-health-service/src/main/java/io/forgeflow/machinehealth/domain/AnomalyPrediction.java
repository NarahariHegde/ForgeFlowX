package io.forgeflow.machinehealth.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** A scored telemetry window, as published on forgeflow.predictions.machine-anomaly.v1. */
public record AnomalyPrediction(
        String eventId,
        String machineId,
        String facilityId,
        Instant windowStart,
        Instant windowEnd,
        double score,
        double threshold,
        AlertState alertState,
        String modelName,
        String modelVersion,
        String baseline,
        List<Contributor> topContributors) {

    /** Instances are bound from JSON written by another team's service, so the contract is checked, not assumed. */
    public AnomalyPrediction {
        if (Objects.isNull(eventId) || Objects.isNull(machineId) || Objects.isNull(windowEnd)
                || Objects.isNull(alertState)) {
            throw new IllegalArgumentException("prediction needs event_id, machine_id, window_end and alert_state");
        }
        if (Double.isNaN(score) || Double.isNaN(threshold)) {
            throw new IllegalArgumentException("prediction score and threshold must be numbers");
        }
        facilityId = Objects.requireNonNullElse(facilityId, "unknown");
        topContributors = List.copyOf(Objects.requireNonNullElse(topContributors, List.of()));
    }
}
