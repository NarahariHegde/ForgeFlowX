package io.forgeflow.notification.adapter.kafka;

import io.forgeflow.notification.application.NotificationService;
import io.forgeflow.notification.domain.PartFact;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.math.BigDecimal;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Storekeepers and planners hear when a spare part drops to its reorder point. */
@Component
public class PartListener {

    record Event(@Nullable String eventId, @Nullable String eventType, @Nullable String occurredAt,
                 @Nullable Part part) {
    }

    record Part(@Nullable String partNumber, @Nullable String name, @Nullable String unit,
                @Nullable BigDecimal onHand, @Nullable BigDecimal reserved, @Nullable BigDecimal available,
                @Nullable BigDecimal reorderPoint) {
    }

    private final JsonMapper json;
    private final NotificationService service;

    public PartListener(JsonMapper json, NotificationService service) {
        this.json = json;
        this.service = service;
    }

    @KafkaListener(topics = "${notification.topics.parts}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event = EventReader.read(json, payload, Event.class, "part");
        if (event.eventType() == null) {
            throw new InvalidEventException("part event without event_type", null);
        }
        if (!PartFact.LOW_STOCK.equals(event.eventType())) {
            return;
        }
        Part p = event.part();
        if (p == null || p.partNumber() == null || p.partNumber().isBlank()) {
            throw new InvalidEventException("part event without part number", null);
        }
        BigDecimal available = p.available();
        if (available == null && p.onHand() != null) {
            available = p.onHand().subtract(Objects.requireNonNullElse(p.reserved(), BigDecimal.ZERO));
        }
        String occurrence = event.eventId() != null ? event.eventId() : event.occurredAt();
        if (available == null || occurrence == null) {
            throw new InvalidEventException("low-stock event without stock level or event id", null);
        }
        String name = p.name() == null || p.name().isBlank() ? p.partNumber() : p.name();
        service.onPart(new PartFact(event.eventType(), p.partNumber(), name, p.unit(), available, p.reorderPoint(),
                occurrence));
    }
}
