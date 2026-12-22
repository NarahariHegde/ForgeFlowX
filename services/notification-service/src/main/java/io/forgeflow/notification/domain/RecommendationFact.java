package io.forgeflow.notification.domain;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What this service needs of a recommendation event. */
public record RecommendationFact(String eventType, UUID id, String machineId, @Nullable String facilityId,
                                 @Nullable String summary, @Nullable Instant createdAt) {

    public static final String OPENED = "recommendation_opened";
    public static final String APPROVED = "recommendation_approved";
    public static final String REJECTED = "recommendation_rejected";

    public boolean decided() {
        return APPROVED.equals(eventType) || REJECTED.equals(eventType);
    }
}
