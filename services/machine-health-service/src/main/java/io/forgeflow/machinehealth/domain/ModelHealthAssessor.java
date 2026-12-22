package io.forgeflow.machinehealth.domain;

/** Maps the scorer's debounced alert state onto a health status. */
public final class ModelHealthAssessor {

    public MachineHealth assess(AnomalyPrediction p) {
        HealthStatus status = switch (p.alertState()) {
            case ALARM -> HealthStatus.AT_RISK;
            case SUSPECT -> HealthStatus.WATCH;
            case NORMAL -> HealthStatus.HEALTHY;
        };
        String reason = switch (p.alertState()) {
            case ALARM -> "anomaly score above threshold in repeated windows";
            case SUSPECT -> "anomaly score above threshold in a single window";
            case NORMAL -> "anomaly score within the healthy range";
        };
        return new MachineHealth(p.machineId(), p.facilityId(), status, AssessmentSource.MODEL, reason,
                p.windowEnd(), p.score(), p.threshold(), p.modelVersion(), p.topContributors());
    }
}
