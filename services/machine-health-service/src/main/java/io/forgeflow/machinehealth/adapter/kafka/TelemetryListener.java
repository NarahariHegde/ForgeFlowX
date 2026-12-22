package io.forgeflow.machinehealth.adapter.kafka;

import io.forgeflow.machinehealth.application.MachineHealthService;
import io.forgeflow.machinehealth.domain.TelemetrySnapshot;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the latest raw reading per machine for the rule-based fallback.
 *
 * Each instance joins with its own consumer group and starts at the end of the topic:
 * the cache is per instance, so every instance must see every reading (broadcast, not
 * load balancing), and old readings are of no use to it. Malformed readings are only
 * counted: the anomaly scorer already dead-letters them.
 */
@Component
public class TelemetryListener {

    record TelemetryEvent(@Nullable String machineId, @Nullable String facilityId, @Nullable Long ts,
                          @Nullable Map<String, @Nullable Double> sensors) {
    }

    private final JsonMapper json;
    private final MachineHealthService service;
    private final Counter malformed;

    public TelemetryListener(JsonMapper json, MachineHealthService service, MeterRegistry metrics) {
        this.json = json;
        this.service = service;
        this.malformed = metrics.counter("machine_health.telemetry.malformed");
    }

    @KafkaListener(topics = "${machine-health.topics.telemetry}",
            groupId = "${spring.application.name}.telemetry.${random.uuid}",
            properties = "auto.offset.reset=latest")
    public void onMessage(String payload) {
        try {
            TelemetryEvent event = json.readValue(payload, TelemetryEvent.class);
            Map<String, Double> sensors = new HashMap<>();
            if (event.sensors() != null) {
                event.sensors().forEach((name, value) -> {
                    if (value != null && !value.isNaN()) {
                        sensors.put(name, value);
                    }
                });
            }
            Long ts = event.ts();
            service.onTelemetry(new TelemetrySnapshot(event.machineId(), event.facilityId(),
                    ts == null ? null : Instant.ofEpochSecond(ts), sensors));
        } catch (RuntimeException e) { // bad input must not stall the partition
            malformed.increment();
        }
    }
}
