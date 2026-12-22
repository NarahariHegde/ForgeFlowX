package io.forgeflow.assetregistry.adapter.kafka;

import io.forgeflow.assetregistry.application.AssetService;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Registers machines that appear in the prediction stream, so a machine is never unknown
 * to the registry just because nobody typed it in. Only the two identifying fields are
 * read (tolerant reader): the rest of the prediction contract may evolve freely.
 */
@Component
public class MachineDiscoveryListener {

    record MachineRef(@Nullable String machineId, @Nullable String facilityId) {
    }

    private final JsonMapper json;
    private final AssetService assets;
    /** Machines this instance already registered; saves a database round trip per prediction. */
    private final Set<String> known = ConcurrentHashMap.newKeySet();

    public MachineDiscoveryListener(JsonMapper json, AssetService assets) {
        this.json = json;
        this.assets = assets;
    }

    @KafkaListener(topics = "${asset-registry.topics.predictions}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        MachineRef ref;
        try {
            ref = json.readValue(payload, MachineRef.class);
        } catch (JacksonException e) {
            throw new InvalidEventException("malformed prediction event", e);
        }
        String machineId = ref.machineId();
        if (machineId == null || machineId.isBlank()) {
            throw new InvalidEventException("prediction event without machine_id", null);
        }
        if (!known.contains(machineId)) {
            String facilityId = ref.facilityId();
            assets.discover(machineId, facilityId == null ? "unknown" : facilityId);
            known.add(machineId); // only after the commit, so a failed attempt is retried
        }
    }
}
