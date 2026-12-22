package io.forgeflow.machinehealth.domain;

/** One feature that deviates from healthy behaviour, as a signed robust z-score. */
public record Contributor(String feature, double robustZ) {
}
