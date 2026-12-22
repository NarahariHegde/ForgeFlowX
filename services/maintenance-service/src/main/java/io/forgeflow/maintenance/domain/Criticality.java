package io.forgeflow.maintenance.domain;

/** This service's own view of asset criticality (it does not share classes with the asset registry). */
public enum Criticality {
    LOW, MEDIUM, HIGH, CRITICAL
}
