package io.forgeflow.inventory.adapter.kafka;

import io.forgeflow.inventory.application.ReservationService;
import io.forgeflow.inventory.domain.WorkOrderRef;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the local work-order projection current and settles reservations when work is
 * completed or cancelled. Tolerant reader: only the fields below are part of this contract.
 */
@Component
public class WorkOrderListener {

    record Event(@Nullable String eventType, @Nullable Instant occurredAt, @Nullable WorkOrder workOrder) {
    }

    record WorkOrder(@Nullable UUID id, @Nullable UUID recommendationId, @Nullable String machineId,
                     @Nullable String status, @Nullable String updatedBy, @Nullable Instant updatedAt,
                     @Nullable Long version) {
    }

    private final JsonMapper json;
    private final ReservationService reservations;

    public WorkOrderListener(JsonMapper json, ReservationService reservations) {
        this.json = json;
        this.reservations = reservations;
    }

    @KafkaListener(topics = "${inventory.topics.work-orders}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event;
        try {
            event = json.readValue(payload, Event.class);
        } catch (JacksonException e) {
            throw new InvalidEventException("malformed work order event", e);
        }
        WorkOrder w = event.workOrder();
        if (w == null || w.id() == null || w.status() == null || w.status().isBlank()) {
            throw new InvalidEventException("work order event without work order id or status", null);
        }
        Instant updatedAt = w.updatedAt() != null ? w.updatedAt()
                : event.occurredAt() != null ? event.occurredAt() : Instant.EPOCH;
        reservations.onWorkOrder(new WorkOrderRef(w.id(), w.recommendationId(), w.machineId(), w.status(),
                w.updatedBy(), updatedAt, w.version() == null ? 0 : w.version()));
    }
}
