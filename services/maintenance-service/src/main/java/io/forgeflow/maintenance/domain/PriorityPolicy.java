package io.forgeflow.maintenance.domain;

import java.util.Optional;

/** Strategy: how urgent a work order is. Replaceable without touching the workflow. */
@FunctionalInterface
public interface PriorityPolicy {

    record Assessment(Priority priority, String basis) {
    }

    /** @param criticality empty when the asset registry does not know the machine or cannot be reached */
    Assessment assess(Optional<Criticality> criticality);

    /** The more a stop of the machine hurts, the sooner it is looked at. */
    PriorityPolicy BY_CRITICALITY = criticality -> criticality
            .map(c -> new Assessment(switch (c) {
                case CRITICAL -> Priority.URGENT;
                case HIGH -> Priority.HIGH;
                case MEDIUM -> Priority.NORMAL;
                case LOW -> Priority.LOW;
            }, "asset criticality " + c))
            .orElseGet(() -> new Assessment(Priority.NORMAL, "default: asset criticality unavailable"));
}
