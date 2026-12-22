package io.forgeflow.reliability.adapter.kafka;

import io.forgeflow.platform.kafka.InvalidEventException;
import io.forgeflow.reliability.application.CaseProjection;
import io.forgeflow.reliability.domain.CaseUpdate;
import io.forgeflow.reliability.domain.Milestone;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Work order progress from forgeflow.maintenance.work-orders.v1. A work order event names its
 * recommendation, so it can be projected before the recommendation's own events arrive.
 */
@Component
public class WorkOrderListener {

    private record Kind(Milestone milestone, String status) {
    }

    private static final Map<String, Kind> TYPES = Map.of(
            "work_order_opened", new Kind(Milestone.NONE, "OPEN"),
            "work_order_scheduled", new Kind(Milestone.SCHEDULED, "SCHEDULED"),
            "work_order_in_progress", new Kind(Milestone.STARTED, "IN_PROGRESS"),
            "work_order_completed", new Kind(Milestone.COMPLETED, "COMPLETED"),
            "work_order_cancelled", new Kind(Milestone.CANCELLED, "CANCELLED"));

    record Event(@Nullable UUID eventId, @Nullable String eventType, @Nullable Instant occurredAt,
                 @Nullable WorkOrder workOrder) {
    }

    record WorkOrder(@Nullable UUID id, @Nullable UUID recommendationId, @Nullable String machineId,
                     @Nullable String facilityId, @Nullable String priority, @Nullable String status,
                     @Nullable String assignee, @Nullable LocalDate scheduledFor, @Nullable Instant updatedAt) {
    }

    private final JsonMapper json;
    private final CaseProjection projection;

    public WorkOrderListener(JsonMapper json, CaseProjection projection) {
        this.json = json;
        this.projection = projection;
    }

    @KafkaListener(topics = "${reliability.topics.work-orders}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event;
        try {
            event = json.readValue(payload, Event.class);
        } catch (JacksonException e) {
            throw new InvalidEventException("malformed work order event", e);
        }
        String type = event.eventType();
        if (type == null) {
            throw new InvalidEventException("work order event without event_type", null);
        }
        Kind kind = TYPES.get(type);
        if (kind == null) {
            return; // a newer producer's event type: not a KPI input
        }
        WorkOrder w = event.workOrder();
        if (event.eventId() == null || w == null || w.id() == null || w.recommendationId() == null
                || w.machineId() == null || w.machineId().isBlank()) {
            throw new InvalidEventException(
                    "work order event without event id, work order id, recommendation id or machine", null);
        }
        Instant at = event.occurredAt() != null ? event.occurredAt() : w.updatedAt();
        if (at == null) {
            throw new InvalidEventException("work order event without any time", null);
        }
        String status = w.status() != null && !w.status().isBlank() ? w.status() : kind.status();
        projection.apply(event.eventId(), CaseUpdate.workOrder(w.recommendationId(), w.machineId(), w.facilityId(),
                at, status, w.id(), w.priority(), w.assignee(), w.scheduledFor(), kind.milestone()));
    }
}
