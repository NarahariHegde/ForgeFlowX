package io.forgeflow.notification.adapter.kafka;

import io.forgeflow.notification.application.NotificationService;
import io.forgeflow.notification.domain.RecommendationFact;
import io.forgeflow.platform.kafka.InvalidEventException;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class RecommendationListener {

    private static final Set<String> HANDLED =
            Set.of(RecommendationFact.OPENED, RecommendationFact.APPROVED, RecommendationFact.REJECTED);

    record Event(@Nullable String eventType, @Nullable Recommendation recommendation) {
    }

    record Recommendation(@Nullable UUID id, @Nullable String machineId, @Nullable String facilityId,
                          @Nullable String summary, @Nullable Instant createdAt) {
    }

    private final JsonMapper json;
    private final NotificationService service;

    public RecommendationListener(JsonMapper json, NotificationService service) {
        this.json = json;
        this.service = service;
    }

    @KafkaListener(topics = "${notification.topics.recommendations}", groupId = "${spring.application.name}")
    public void onMessage(String payload) {
        Event event = EventReader.read(json, payload, Event.class, "recommendation");
        if (event.eventType() == null) {
            throw new InvalidEventException("recommendation event without event_type", null);
        }
        if (!HANDLED.contains(event.eventType())) {
            return;
        }
        Recommendation r = event.recommendation();
        if (r == null || r.id() == null || r.machineId() == null || r.machineId().isBlank()) {
            throw new InvalidEventException("recommendation event without recommendation id or machine", null);
        }
        service.onRecommendation(new RecommendationFact(event.eventType(), r.id(), r.machineId(), r.facilityId(),
                r.summary(), r.createdAt()));
    }
}
