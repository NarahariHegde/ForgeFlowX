package io.forgeflow.machinehealth.domain;

public enum AssessmentSource {
    /** Anomaly model prediction. */
    MODEL,
    /** Static engineering limits, used while no fresh prediction exists. */
    RULES,
    NONE
}
