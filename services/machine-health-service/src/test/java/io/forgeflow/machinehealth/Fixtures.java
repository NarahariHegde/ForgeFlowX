package io.forgeflow.machinehealth;

import io.forgeflow.machinehealth.domain.AlertState;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.machinehealth.domain.Contributor;
import io.forgeflow.machinehealth.domain.TelemetrySnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class Fixtures {

    static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private Fixtures() {
    }

    /** The n-th 30-minute window of a machine. */
    static AnomalyPrediction prediction(String machineId, int window, AlertState state) {
        Instant end = T0.plusSeconds(1800L * (window + 1) - 60);
        boolean anomalous = state != AlertState.NORMAL;
        return new AnomalyPrediction(machineId + "-" + window, machineId, "plant-1", end.minusSeconds(1740), end,
                anomalous ? 9.5 : 1.2, 4.0, state, "machine-anomaly", "v3", "machine",
                anomalous ? List.of(new Contributor("vibration_rms_mm_s__mean", 7.4)) : List.of());
    }

    static TelemetrySnapshot reading(String machineId, Instant ts, double vibration) {
        return new TelemetrySnapshot(machineId, "plant-1", ts,
                Map.of("vibration_rms_mm_s", vibration, "bearing_temp_c", 55.0));
    }
}
