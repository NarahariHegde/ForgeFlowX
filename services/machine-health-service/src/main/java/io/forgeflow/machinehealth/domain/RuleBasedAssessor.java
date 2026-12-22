package io.forgeflow.machinehealth.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Fallback when the model is silent: static engineering limits on the latest reading.
 * It is deliberately blunt, so it can only raise WATCH and never opens a recommendation.
 */
public final class RuleBasedAssessor {

    /** Inclusive operating band of one sensor; a null bound is not checked. */
    public record Limit(@Nullable Double min, @Nullable Double max) {
        boolean violatedBy(double value) {
            return (min != null && value < min) || (max != null && value > max);
        }
    }

    private final Map<String, Limit> limits;

    public RuleBasedAssessor(Map<String, Limit> limits) {
        this.limits = Map.copyOf(limits);
    }

    public MachineHealth assess(TelemetrySnapshot reading) {
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<String, Limit> rule : new java.util.TreeMap<>(limits).entrySet()) {
            Double value = reading.sensors().get(rule.getKey());
            if (value == null) {
                continue;
            }
            checked++;
            if (rule.getValue().violatedBy(value)) {
                violations.add(rule.getKey() + "=" + value);
            }
        }
        if (checked == 0) {
            return MachineHealth.unknown(reading.machineId(), reading.facilityId(),
                    "no model prediction and no usable sensor values");
        }
        boolean ok = violations.isEmpty();
        String reason = ok
                ? "no fresh model prediction; latest reading is within static engineering limits"
                : "no fresh model prediction; outside static engineering limits: " + String.join(", ", violations);
        return new MachineHealth(reading.machineId(), reading.facilityId(),
                ok ? HealthStatus.HEALTHY : HealthStatus.WATCH, AssessmentSource.RULES, reason,
                reading.ts(), null, null, null, List.of());
    }
}
