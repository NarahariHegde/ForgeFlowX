package io.forgeflow.machinehealth.domain;

public enum HealthStatus {
    HEALTHY,
    /** Something deviates; keep an eye on it. Never triggers a recommendation. */
    WATCH,
    /** Persistent model alarm; a maintenance recommendation awaits a human decision. */
    AT_RISK,
    /** Nothing recent enough to judge. */
    UNKNOWN
}
