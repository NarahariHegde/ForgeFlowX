package io.forgeflow.maintenance.adapter.kafka;

import io.forgeflow.maintenance.MaintenanceProperties;
import io.forgeflow.maintenance.application.port.WorkOrderEvents;
import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.platform.outbox.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class OutboxWorkOrderEvents implements WorkOrderEvents {

    /** Wire contract of forgeflow.maintenance.work-orders.v1. */
    record WorkOrderEvent(UUID eventId, int schemaVersion, String eventType, Instant occurredAt,
                          WorkOrder workOrder) {
    }

    private final Outbox outbox;
    private final Clock clock;
    private final String topic;

    OutboxWorkOrderEvents(Outbox outbox, Clock clock, MaintenanceProperties properties) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = properties.topics().workOrders();
    }

    @Override
    public void publish(String eventType, WorkOrder workOrder) {
        outbox.enqueue(topic, workOrder.machineId(),
                new WorkOrderEvent(UUID.randomUUID(), 1, eventType, clock.instant(), workOrder));
    }
}
