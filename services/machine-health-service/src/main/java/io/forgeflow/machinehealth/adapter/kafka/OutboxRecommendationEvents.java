package io.forgeflow.machinehealth.adapter.kafka;

import io.forgeflow.machinehealth.MachineHealthProperties;
import io.forgeflow.machinehealth.application.port.RecommendationEvents;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.platform.outbox.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Publishes through the transactional outbox, keyed by machine so a machine's events stay ordered. */
@Component
class OutboxRecommendationEvents implements RecommendationEvents {

    /** Wire contract of forgeflow.maintenance.recommendations.v1. */
    record RecommendationEvent(UUID eventId, int schemaVersion, String eventType, Instant occurredAt,
                               MaintenanceRecommendation recommendation) {
    }

    private final Outbox outbox;
    private final Clock clock;
    private final String topic;

    OutboxRecommendationEvents(Outbox outbox, Clock clock, MachineHealthProperties properties) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = properties.topics().recommendations();
    }

    @Override
    public void publish(String eventType, MaintenanceRecommendation recommendation) {
        outbox.enqueue(topic, recommendation.machineId(),
                new RecommendationEvent(UUID.randomUUID(), 1, eventType, clock.instant(), recommendation));
    }
}
