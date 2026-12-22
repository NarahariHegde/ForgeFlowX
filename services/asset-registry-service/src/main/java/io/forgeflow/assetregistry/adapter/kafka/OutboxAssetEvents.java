package io.forgeflow.assetregistry.adapter.kafka;

import io.forgeflow.assetregistry.AssetRegistryProperties;
import io.forgeflow.assetregistry.application.port.AssetEvents;
import io.forgeflow.assetregistry.domain.Asset;
import io.forgeflow.platform.outbox.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class OutboxAssetEvents implements AssetEvents {

    /** Wire contract of forgeflow.assets.machines.v1. */
    record AssetEvent(UUID eventId, int schemaVersion, String eventType, Instant occurredAt, Asset asset) {
    }

    private final Outbox outbox;
    private final Clock clock;
    private final String topic;

    OutboxAssetEvents(Outbox outbox, Clock clock, AssetRegistryProperties properties) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = properties.topics().assets();
    }

    @Override
    public void publish(String eventType, Asset asset) {
        outbox.enqueue(topic, asset.machineId(),
                new AssetEvent(UUID.randomUUID(), 1, eventType, clock.instant(), asset));
    }
}
