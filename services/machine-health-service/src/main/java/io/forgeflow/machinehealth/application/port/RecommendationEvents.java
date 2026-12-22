package io.forgeflow.machinehealth.application.port;

import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;

/** Outbound port: tells the rest of the platform that a recommendation was opened, updated or decided. */
public interface RecommendationEvents {

    String OPENED = "recommendation_opened";
    String UPDATED = "recommendation_updated";
    String APPROVED = "recommendation_approved";
    String REJECTED = "recommendation_rejected";

    /** Called inside the transaction that changed the recommendation. */
    void publish(String eventType, MaintenanceRecommendation recommendation);
}
