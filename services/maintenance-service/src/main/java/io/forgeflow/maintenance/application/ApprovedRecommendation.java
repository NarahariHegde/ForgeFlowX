package io.forgeflow.maintenance.application;

import java.util.UUID;

/** What this service needs to know about an approved recommendation. */
public record ApprovedRecommendation(UUID recommendationId, String machineId, String facilityId, String summary,
                                     String approvedBy) {
}
