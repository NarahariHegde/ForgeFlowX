package io.forgeflow.machinehealth.application;

import io.forgeflow.machinehealth.application.port.RecommendationEvents;
import io.forgeflow.machinehealth.application.port.RecommendationRepository;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.machinehealth.domain.RecommendationSummary;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use cases around recommendations. State change and event are written in one transaction. */
@Service
public class RecommendationService {

    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);

    private final RecommendationRepository repository;
    private final RecommendationEvents events;
    private final Clock clock;

    public RecommendationService(RecommendationRepository repository, RecommendationEvents events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Opens a recommendation for a new alarm episode. A machine has at most one awaiting a
     * decision: if there is one already, it is brought up to date with this alarm instead.
     * The caller holds the machine's lock, so two alarms cannot both find "none pending".
     */
    @Transactional
    public MaintenanceRecommendation openFor(AnomalyPrediction alarm) {
        MaintenanceRecommendation candidate = MaintenanceRecommendation.open(UUID.randomUUID(), alarm, clock.instant());
        MaintenanceRecommendation stored = repository.findPendingFor(alarm.machineId())
                .map(pending -> repository.update(pending.refreshedWith(candidate)))
                .orElseGet(() -> {
                    repository.insert(candidate);
                    return candidate;
                });
        boolean created = stored.id().equals(candidate.id());
        log.info("{} recommendation {} for machine {} (model {})", created ? "opened" : "refreshed",
                stored.id(), alarm.machineId(), alarm.modelVersion());
        events.publish(created ? RecommendationEvents.OPENED : RecommendationEvents.UPDATED, stored);
        return stored;
    }

    /** @param decidedBy the authenticated person; never taken from the request body */
    @Transactional
    public MaintenanceRecommendation decide(UUID id, boolean approve, String decidedBy, @Nullable String note) {
        if (decidedBy.isBlank()) {
            throw new IllegalArgumentException("a decision needs a named person");
        }
        if (!approve && (note == null || note.isBlank())) {
            throw new IllegalArgumentException("a note explaining the rejection is required");
        }
        MaintenanceRecommendation current = repository.find(id)
                .orElseThrow(() -> new RecommendationNotFoundException(id));
        MaintenanceRecommendation decided = repository.update(current.decide(approve, decidedBy, note, clock.instant()));
        log.info("recommendation {} {} by {}", id, decided.status(), decidedBy);
        events.publish(approve ? RecommendationEvents.APPROVED : RecommendationEvents.REJECTED, decided);
        return decided;
    }

    @Transactional(readOnly = true)
    public MaintenanceRecommendation get(UUID id) {
        return repository.find(id).orElseThrow(() -> new RecommendationNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<MaintenanceRecommendation> list(@Nullable RecommendationStatus status, int limit, int offset) {
        return list(status, null, limit, offset);
    }

    @Transactional(readOnly = true)
    public List<MaintenanceRecommendation> list(@Nullable RecommendationStatus status, @Nullable String machineId,
                                                int limit, int offset) {
        return repository.findAll(status, machineId, limit, offset);
    }

    @Transactional(readOnly = true)
    public RecommendationSummary summary() {
        return repository.summarize();
    }
}
