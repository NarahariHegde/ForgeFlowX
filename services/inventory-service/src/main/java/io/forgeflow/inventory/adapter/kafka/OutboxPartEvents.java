package io.forgeflow.inventory.adapter.kafka;

import io.forgeflow.inventory.InventoryProperties;
import io.forgeflow.inventory.application.port.PartEvents;
import io.forgeflow.inventory.domain.Part;
import io.forgeflow.platform.outbox.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class OutboxPartEvents implements PartEvents {

    /** Wire contract of forgeflow.inventory.parts.v1, keyed by part number. */
    record PartEvent(UUID eventId, int schemaVersion, String eventType, Instant occurredAt, Part part) {
    }

    private final Outbox outbox;
    private final Clock clock;
    private final String topic;

    OutboxPartEvents(Outbox outbox, Clock clock, InventoryProperties properties) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = properties.topics().parts();
    }

    @Override
    public void publish(String eventType, Part part) {
        outbox.enqueue(topic, part.partNumber(),
                new PartEvent(UUID.randomUUID(), 1, eventType, clock.instant(), part));
    }
}
