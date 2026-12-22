package io.forgeflow.maintenance.adapter.kafka;

import io.forgeflow.maintenance.application.ApprovedRecommendation;
import io.forgeflow.maintenance.application.WorkOrderService;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reacts to approvals only; every other recommendation event is skipped. The event is
 * read tolerantly: fields this service does not need are not part of its contract.
 */
@Component
public class RecommendationListener {

    static final String APPROVED = "recommendation_approved";

    record Event(@Nullable String eventType, @Nullable Recommendation recommendation) {
    }

    record Recommendation(@Nullable UUID id, @Nullable String machineId, @Nullable String facilityId,
                          @Nullable String summary, @Nullable Decision decision) {
    }

    record Decision(@Nullable String decidedBy) {
    }

    private final JsonMapper json;
    private final WorkOrderService service;

    public RecommendationListener(JsonMapper json, WorkOrderService service) {
        this.json = json;
        this.service = service;
    }

    @KafkaListener(topics = "${maintenance.topics.recommendations}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event;
        try {
            event = json.readValue(payload, Event.class);
        } catch (JacksonException e) {
            throw new InvalidEventException("malformed recommendation event", e);
        }
        if (!APPROVED.equals(event.eventType())) {
            return;
        }
        Recommendation r = event.recommendation();
        if (r == null || r.id() == null || r.machineId() == null || r.decision() == null
                || r.decision().decidedBy() == null) {
            throw new InvalidEventException("approval event without recommendation id, machine or approver", null);
        }
        service.openFor(new ApprovedRecommendation(r.id(), r.machineId(),
                r.facilityId() == null ? "unknown" : r.facilityId(),
                r.summary() == null ? "Inspect machine " + r.machineId() : r.summary(),
                r.decision().decidedBy()));
    }
}
