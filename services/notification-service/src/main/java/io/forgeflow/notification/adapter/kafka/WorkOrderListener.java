package io.forgeflow.notification.adapter.kafka;

import io.forgeflow.notification.application.NotificationService;
import io.forgeflow.notification.domain.WorkOrderFact;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class WorkOrderListener {

    private static final String PREFIX = "work_order_";

    record Event(@Nullable String eventType, @Nullable WorkOrder workOrder) {
    }

    record WorkOrder(@Nullable UUID id, @Nullable UUID recommendationId, @Nullable String machineId,
                     @Nullable String summary, @Nullable String priority, @Nullable String status,
                     @Nullable String assignee, @Nullable LocalDate scheduledFor, @Nullable String closingNote,
                     @Nullable String updatedBy, @Nullable Long version) {
    }

    private final JsonMapper json;
    private final NotificationService service;

    public WorkOrderListener(JsonMapper json, NotificationService service) {
        this.json = json;
        this.service = service;
    }

    @KafkaListener(topics = "${notification.topics.work-orders}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event = EventReader.read(json, payload, Event.class, "work order");
        String type = event.eventType();
        if (type == null || !type.startsWith(PREFIX)) {
            throw new InvalidEventException("work order event without a work_order_* event_type", null);
        }
        WorkOrder w = event.workOrder();
        if (w == null || w.id() == null || w.machineId() == null || w.machineId().isBlank()) {
            throw new InvalidEventException("work order event without work order id or machine", null);
        }
        service.onWorkOrder(new WorkOrderFact(type, w.id(), w.recommendationId(), w.machineId(), w.summary(),
                w.priority(), w.status() != null ? w.status() : statusOf(type), w.assignee(), w.scheduledFor(),
                w.closingNote(), w.updatedBy(), w.version() == null ? 0 : w.version()));
    }

    /** work_order_in_progress -> IN_PROGRESS; work_order_opened -> OPEN. */
    static String statusOf(String eventType) {
        String status = eventType.substring(PREFIX.length()).toUpperCase(Locale.ROOT);
        return "OPENED".equals(status) ? "OPEN" : status;
    }
}
