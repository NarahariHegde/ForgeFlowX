package io.forgeflow.notification.adapter.kafka;

import io.forgeflow.notification.application.NotificationService;
import io.forgeflow.platform.kafka.InvalidEventException;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Asset admins are asked to confirm machines the platform found on its own. */
@Component
public class AssetListener {

    static final String DISCOVERED = "asset_discovered";

    record Event(@Nullable String eventType, @Nullable Asset asset) {
    }

    record Asset(@Nullable String machineId, @Nullable String facilityId) {
    }

    private final JsonMapper json;
    private final NotificationService service;

    public AssetListener(JsonMapper json, NotificationService service) {
        this.json = json;
        this.service = service;
    }

    @KafkaListener(topics = "${notification.topics.assets}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event = EventReader.read(json, payload, Event.class, "asset");
        if (event.eventType() == null) {
            throw new InvalidEventException("asset event without event_type", null);
        }
        if (!DISCOVERED.equals(event.eventType())) {
            return;
        }
        Asset a = event.asset();
        if (a == null || a.machineId() == null || a.machineId().isBlank()) {
            throw new InvalidEventException("asset event without machine id", null);
        }
        service.onMachineDiscovered(a.machineId(), a.facilityId());
    }
}
