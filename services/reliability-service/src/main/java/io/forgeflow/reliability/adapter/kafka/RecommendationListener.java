package io.forgeflow.reliability.adapter.kafka;

import io.forgeflow.platform.kafka.InvalidEventException;
import io.forgeflow.reliability.application.CaseProjection;
import io.forgeflow.reliability.domain.CaseUpdate;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Alarms and decisions from forgeflow.maintenance.recommendations.v1. Tolerant reader: only
 * the fields the KPIs need are part of this service's contract; unknown event types are skipped.
 */
@Component
public class RecommendationListener {

    /** Event type to the decision it records, if any. */
    private static final Map<String, String> TYPES = Map.of(
            "recommendation_opened", "",
            "recommendation_updated", "",
            "recommendation_approved", CaseUpdate.APPROVED,
            "recommendation_rejected", CaseUpdate.REJECTED);

    record Event(@Nullable UUID eventId, @Nullable String eventType, @Nullable Instant occurredAt,
                 @Nullable Recommendation recommendation) {
    }

    record Recommendation(@Nullable UUID id, @Nullable String machineId, @Nullable String facilityId,
                          @Nullable String status, @Nullable Instant createdAt, @Nullable Decision decision) {
    }

    record Decision(@Nullable String decidedBy, @Nullable Instant decidedAt) {
    }

    private final JsonMapper json;
    private final CaseProjection projection;

    public RecommendationListener(JsonMapper json, CaseProjection projection) {
        this.json = json;
        this.projection = projection;
    }

    @KafkaListener(topics = "${reliability.topics.recommendations}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event;
        try {
            event = json.readValue(payload, Event.class);
        } catch (JacksonException e) {
            throw new InvalidEventException("malformed recommendation event", e);
        }
        String type = event.eventType();
        if (type == null) {
            throw new InvalidEventException("recommendation event without event_type", null);
        }
        if (!TYPES.containsKey(type)) {
            return; // a newer producer's event type: not a KPI input
        }
        Recommendation r = event.recommendation();
        if (event.eventId() == null || r == null || r.id() == null || r.machineId() == null
                || r.machineId().isBlank()) {
            throw new InvalidEventException("recommendation event without event id, recommendation id or machine", null);
        }
        Decision d = r.decision();
        String decision = TYPES.get(type).isEmpty() ? decisionFromStatus(r.status()) : TYPES.get(type);
        Instant decidedAt = decision == null ? null : d == null || d.decidedAt() == null ? event.occurredAt() : d.decidedAt();
        Instant at = first(event.occurredAt(), decidedAt, r.createdAt());
        if (at == null) {
            throw new InvalidEventException("recommendation event without any time", null);
        }
        String status = r.status() != null && !r.status().isBlank() ? r.status()
                : decision != null ? decision : "PENDING_APPROVAL";
        projection.apply(event.eventId(), CaseUpdate.recommendation(r.id(), r.machineId(), r.facilityId(), at,
                status, r.createdAt(), decision, decision == null || d == null ? null : d.decidedBy(), decidedAt));
    }

    private static @Nullable String decisionFromStatus(@Nullable String status) {
        return CaseUpdate.APPROVED.equals(status) || CaseUpdate.REJECTED.equals(status) ? status : null;
    }

    private static @Nullable Instant first(@Nullable Instant a, @Nullable Instant b, @Nullable Instant c) {
        return a != null ? a : b != null ? b : c;
    }
}
