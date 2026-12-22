package io.forgeflow.machinehealth.application.port;

import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.machinehealth.domain.RecommendationSummary;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface RecommendationRepository {

    void insert(MaintenanceRecommendation recommendation);

    /**
     * Optimistic update: succeeds only if nobody changed the recommendation since it was read.
     *
     * @return the stored state, with its version advanced
     * @throws io.forgeflow.platform.web.ConflictException when the version is stale
     */
    MaintenanceRecommendation update(MaintenanceRecommendation recommendation);

    Optional<MaintenanceRecommendation> find(UUID id);

    Optional<MaintenanceRecommendation> findPendingFor(String machineId);

    /** Newest first; a null criterion matches everything. */
    List<MaintenanceRecommendation> findAll(@Nullable RecommendationStatus status, @Nullable String machineId,
                                            int limit, int offset);

    RecommendationSummary summarize();
}
