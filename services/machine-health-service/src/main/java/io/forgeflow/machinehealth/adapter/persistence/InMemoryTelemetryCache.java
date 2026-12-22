package io.forgeflow.machinehealth.adapter.persistence;

import io.forgeflow.machinehealth.application.port.TelemetryCache;
import io.forgeflow.machinehealth.domain.TelemetrySnapshot;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Per-instance cache. Every instance reads the whole telemetry topic (see TelemetryListener),
 * so each one converges on the same content without shared storage.
 */
@Component
class InMemoryTelemetryCache implements TelemetryCache {

    private final ConcurrentHashMap<String, TelemetrySnapshot> latest = new ConcurrentHashMap<>();

    @Override
    public void offer(TelemetrySnapshot reading) {
        latest.merge(reading.machineId(), reading,
                (current, candidate) -> candidate.ts().isAfter(current.ts()) ? candidate : current);
    }

    @Override
    public Optional<TelemetrySnapshot> get(String machineId) {
        return Optional.ofNullable(latest.get(machineId));
    }

    @Override
    public Collection<TelemetrySnapshot> all() {
        return List.copyOf(latest.values());
    }
}
