package io.forgeflow.machinehealth;

import io.forgeflow.machinehealth.application.port.PredictionHistory;
import io.forgeflow.machinehealth.application.port.PredictionStore;
import io.forgeflow.machinehealth.application.port.RecommendationRepository;
import io.forgeflow.machinehealth.application.port.TelemetryCache;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.machinehealth.domain.RecommendationSummary;
import io.forgeflow.machinehealth.domain.ScorePoint;
import io.forgeflow.machinehealth.domain.TelemetrySnapshot;
import io.forgeflow.platform.web.ConflictException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Test doubles for the outbound ports: the application core is tested without a database. */
final class InMemoryPorts {

    private InMemoryPorts() {
    }

    static final class Predictions implements PredictionStore {
        private final Map<String, AnomalyPrediction> latest = new HashMap<>();

        @Override
        public Optional<AnomalyPrediction> lockLatest(String machineId) {
            return find(machineId);
        }

        @Override
        public void save(AnomalyPrediction prediction) {
            latest.put(prediction.machineId(), prediction);
        }

        @Override
        public Optional<AnomalyPrediction> find(String machineId) {
            return Optional.ofNullable(latest.get(machineId));
        }

        @Override
        public List<AnomalyPrediction> findAll() {
            return List.copyOf(latest.values());
        }
    }

    static final class Telemetry implements TelemetryCache {
        private final Map<String, TelemetrySnapshot> latest = new HashMap<>();

        @Override
        public void offer(TelemetrySnapshot reading) {
            latest.merge(reading.machineId(), reading, (a, b) -> b.ts().isAfter(a.ts()) ? b : a);
        }

        @Override
        public Optional<TelemetrySnapshot> get(String machineId) {
            return Optional.ofNullable(latest.get(machineId));
        }

        @Override
        public Collection<TelemetrySnapshot> all() {
            return List.copyOf(latest.values());
        }
    }

    static final class Recommendations implements RecommendationRepository {
        private final Map<UUID, MaintenanceRecommendation> byId = new LinkedHashMap<>();

        @Override
        public void insert(MaintenanceRecommendation recommendation) {
            byId.put(recommendation.id(), recommendation);
        }

        @Override
        public MaintenanceRecommendation update(MaintenanceRecommendation r) {
            if (byId.get(r.id()).version() != r.version()) {
                throw new ConflictException("stale version");
            }
            MaintenanceRecommendation stored = new MaintenanceRecommendation(r.id(), r.machineId(), r.facilityId(),
                    r.status(), r.summary(), r.evidence(), r.createdAt(), r.decision(), r.version() + 1);
            byId.put(r.id(), stored);
            return stored;
        }

        @Override
        public Optional<MaintenanceRecommendation> find(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<MaintenanceRecommendation> findPendingFor(String machineId) {
            return byId.values().stream().filter(r -> r.isPending() && r.machineId().equals(machineId)).findFirst();
        }

        @Override
        public List<MaintenanceRecommendation> findAll(@Nullable RecommendationStatus status,
                                                       @Nullable String machineId, int limit, int offset) {
            List<MaintenanceRecommendation> all = new ArrayList<>(byId.values());
            return all.reversed().stream().filter(r -> status == null || r.status() == status)
                    .filter(r -> machineId == null || r.machineId().equals(machineId))
                    .skip(offset).limit(limit).toList();
        }

        @Override
        public RecommendationSummary summarize() {
            Map<RecommendationStatus, Long> byStatus = new HashMap<>();
            byId.values().forEach(r -> byStatus.merge(r.status(), 1L, Long::sum));
            Instant oldest = byId.values().stream().filter(MaintenanceRecommendation::isPending)
                    .map(MaintenanceRecommendation::createdAt).min(Comparator.naturalOrder()).orElse(null);
            return new RecommendationSummary(byStatus, oldest);
        }
    }

    static final class History implements PredictionHistory {
        private final TreeMap<String, ScorePoint> points = new TreeMap<>();

        @Override
        public void record(AnomalyPrediction p) {
            points.putIfAbsent(p.machineId() + "|" + p.windowEnd(), new ScorePoint(p.windowEnd(), p.score(),
                    p.threshold(), p.alertState(), p.modelVersion(), p.baseline()));
        }

        @Override
        public List<ScorePoint> recent(String machineId, int limit) {
            List<ScorePoint> mine = points.entrySet().stream().filter(e -> e.getKey().startsWith(machineId + "|"))
                    .map(Map.Entry::getValue).sorted(Comparator.comparing(ScorePoint::windowEnd)).toList();
            return mine.subList(Math.max(0, mine.size() - limit), mine.size());
        }

        @Override
        public int purgeRecordedBefore(Instant cutoff) {
            return 0;
        }
    }
}
