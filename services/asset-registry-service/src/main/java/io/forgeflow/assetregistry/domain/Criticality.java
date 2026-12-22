package io.forgeflow.assetregistry.domain;

/** How much a stop of this machine hurts production. Drives maintenance priority downstream. */
public enum Criticality {
    LOW, MEDIUM, HIGH, CRITICAL
}
