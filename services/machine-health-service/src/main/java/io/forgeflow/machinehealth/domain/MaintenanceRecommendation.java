package io.forgeflow.machinehealth.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A proposal to inspect a machine. The platform only proposes: nothing downstream
 * may act on it until a named person has approved it.
 */
public record MaintenanceRecommendation(
        UUID id,
        String machineId,
        String facilityId,
        RecommendationStatus status,
        String summary,
        Evidence evidence,
        Instant createdAt,
        @Nullable Decision decision,
        long version) {

    /** The prediction that triggered the recommendation, kept for audit. */
    public record Evidence(String predictionEventId, Instant windowEnd, double score, double threshold,
                           String modelName, String modelVersion, String baseline,
                           List<Contributor> topContributors) {
    }

    public record Decision(String decidedBy, Instant decidedAt, @Nullable String note) {
    }

    public static MaintenanceRecommendation open(UUID id, AnomalyPrediction p, Instant now) {
        String summary = "Inspect machine " + p.machineId() + ": persistent anomaly"
                + (p.topContributors().isEmpty() ? "" : " led by " + p.topContributors().get(0).feature())
                // A machine without its own baseline is judged against the fleet, which is less reliable.
                + ("machine".equals(p.baseline()) ? "" : " (machine still compared to fleet baseline)");
        return new MaintenanceRecommendation(id, p.machineId(), p.facilityId(),
                RecommendationStatus.PENDING_APPROVAL, summary,
                new Evidence(p.eventId(), p.windowEnd(), p.score(), p.threshold(), p.modelName(),
                        p.modelVersion(), p.baseline(), p.topContributors()),
                now, null, 0);
    }

    /** A newer alarm episode replaces the evidence of a recommendation nobody has decided yet. */
    public MaintenanceRecommendation refreshedWith(MaintenanceRecommendation newer) {
        if (!isPending()) {
            throw new IllegalStateException("recommendation " + id + " was already " + status);
        }
        return new MaintenanceRecommendation(id, machineId, facilityId, status, newer.summary(), newer.evidence(),
                createdAt, null, version);
    }

    public boolean isPending() {
        return status == RecommendationStatus.PENDING_APPROVAL;
    }

    public MaintenanceRecommendation decide(boolean approve, String decidedBy, @Nullable String note, Instant now) {
        if (!isPending()) {
            throw new IllegalStateException("recommendation " + id + " was already " + status);
        }
        return new MaintenanceRecommendation(id, machineId, facilityId,
                approve ? RecommendationStatus.APPROVED : RecommendationStatus.REJECTED,
                summary, evidence, createdAt, new Decision(decidedBy, now, note), version);
    }
}
