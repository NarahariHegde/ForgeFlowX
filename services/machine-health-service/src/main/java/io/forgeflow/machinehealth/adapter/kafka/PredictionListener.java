package io.forgeflow.machinehealth.adapter.kafka;

import io.forgeflow.machinehealth.application.MachineHealthService;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.platform.kafka.InvalidEventException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Inbound adapter: translates the wire format and delegates; no business rules here. */
@Component
public class PredictionListener {

    private final JsonMapper json;
    private final MachineHealthService service;
    private final Counter accepted;
    private final Counter ignored;

    public PredictionListener(JsonMapper json, MachineHealthService service, MeterRegistry metrics) {
        this.json = json;
        this.service = service;
        this.accepted = metrics.counter("machine_health.predictions", "outcome", "accepted");
        this.ignored = metrics.counter("machine_health.predictions", "outcome", "duplicate_or_stale");
    }

    @KafkaListener(topics = "${machine-health.topics.predictions}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        AnomalyPrediction prediction;
        try {
            prediction = json.readValue(payload, AnomalyPrediction.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new InvalidEventException("malformed prediction event", e);
        }
        (service.onPrediction(prediction) ? accepted : ignored).increment();
    }
}
