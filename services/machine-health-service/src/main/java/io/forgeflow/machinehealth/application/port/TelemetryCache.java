package io.forgeflow.machinehealth.application.port;

import io.forgeflow.machinehealth.domain.TelemetrySnapshot;
import java.util.Collection;
import java.util.Optional;

/** Newest raw reading per machine: derived, rebuildable data, so it is not persisted. */
public interface TelemetryCache {

    /** Keeps the reading only if it is newer than what is cached. */
    void offer(TelemetrySnapshot reading);

    Optional<TelemetrySnapshot> get(String machineId);

    Collection<TelemetrySnapshot> all();
}
