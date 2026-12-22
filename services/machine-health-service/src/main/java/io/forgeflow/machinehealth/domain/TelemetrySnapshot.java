package io.forgeflow.machinehealth.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Latest raw reading of a machine; a missing sensor is simply absent from the map. */
public record TelemetrySnapshot(String machineId, String facilityId, Instant ts, Map<String, Double> sensors) {

    public TelemetrySnapshot {
        if (Objects.isNull(machineId) || Objects.isNull(ts)) {
            throw new IllegalArgumentException("telemetry needs machine_id and ts");
        }
        facilityId = Objects.requireNonNullElse(facilityId, "unknown");
        sensors = Map.copyOf(Objects.requireNonNullElse(sensors, Map.of()));
    }
}
