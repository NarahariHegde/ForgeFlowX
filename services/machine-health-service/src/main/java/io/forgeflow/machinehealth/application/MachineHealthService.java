package io.forgeflow.machinehealth.application;

import io.forgeflow.machinehealth.MachineHealthProperties;
import io.forgeflow.machinehealth.application.port.PredictionHistory;
import io.forgeflow.machinehealth.application.port.PredictionStore;
import io.forgeflow.machinehealth.application.port.TelemetryCache;
import io.forgeflow.machinehealth.domain.AlertState;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.machinehealth.domain.MachineHealth;
import io.forgeflow.machinehealth.domain.ModelHealthAssessor;
import io.forgeflow.machinehealth.domain.RuleBasedAssessor;
import io.forgeflow.machinehealth.domain.ScorePoint;
import io.forgeflow.machinehealth.domain.TelemetrySnapshot;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps the latest facts per machine and derives health from them on read.
 *
 * Freshness is judged in event time (a prediction is stale when telemetry has moved
 * on without a newer one), so a replayed or delayed stream is assessed the same way
 * as a live one.
 */
@Service
public class MachineHealthService {

    private final PredictionStore predictions;
    private final PredictionHistory history;
    private final TelemetryCache telemetry;
    private final RecommendationService recommendations;
    private final ModelHealthAssessor modelAssessor = new ModelHealthAssessor();
    private final RuleBasedAssessor ruleAssessor;
    private final Duration maxPredictionAge;

    public MachineHealthService(PredictionStore predictions, PredictionHistory history, TelemetryCache telemetry,
                                RecommendationService recommendations, MachineHealthProperties properties) {
        this.predictions = predictions;
        this.history = history;
        this.telemetry = telemetry;
        this.recommendations = recommendations;
        this.ruleAssessor = new RuleBasedAssessor(properties.limits());
        this.maxPredictionAge = properties.maxPredictionAge();
    }

    /**
     * Idempotent consumer: prediction, recommendation and its event commit together, and a
     * redelivered or out-of-order prediction changes nothing.
     *
     * @return false when the prediction was a replay or older than what is already known
     */
    @Transactional
    public boolean onPrediction(AnomalyPrediction prediction) {
        Optional<AnomalyPrediction> previous = predictions.lockLatest(prediction.machineId());
        if (previous.isPresent() && !prediction.windowEnd().isAfter(previous.get().windowEnd())) {
            return false;
        }
        predictions.save(prediction);
        history.record(prediction);
        // Only the transition into alarm opens a recommendation: a rejected one is not
        // reopened by every further window of the same episode.
        boolean entersAlarm = prediction.alertState() == AlertState.ALARM
                && previous.map(p -> p.alertState() != AlertState.ALARM).orElse(true);
        if (entersAlarm) {
            recommendations.openFor(prediction);
        }
        return true;
    }

    public void onTelemetry(TelemetrySnapshot reading) {
        telemetry.offer(reading);
    }

    @Transactional(readOnly = true)
    public Optional<MachineHealth> health(String machineId) {
        AnomalyPrediction prediction = predictions.find(machineId).orElse(null);
        TelemetrySnapshot reading = telemetry.get(machineId).orElse(null);
        return prediction == null && reading == null
                ? Optional.empty() : Optional.of(assess(prediction, reading));
    }

    /**
     * How the machine's anomaly score developed: its newest scored windows, oldest first.
     *
     * @return empty when the machine is not known at all (neither predictions nor telemetry)
     */
    @Transactional(readOnly = true)
    public Optional<List<ScorePoint>> scoreHistory(String machineId, int limit) {
        List<ScorePoint> points = history.recent(machineId, limit);
        if (points.isEmpty() && predictions.find(machineId).isEmpty() && telemetry.get(machineId).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(points);
    }

    /** Every known machine, ordered by id. */
    @Transactional(readOnly = true)
    public List<MachineHealth> fleet() {
        TreeMap<String, AnomalyPrediction> byMachine = new TreeMap<>();
        predictions.findAll().forEach(p -> byMachine.put(p.machineId(), p));
        TreeMap<String, MachineHealth> fleet = new TreeMap<>();
        byMachine.forEach((id, p) -> fleet.put(id, assess(p, telemetry.get(id).orElse(null))));
        telemetry.all().forEach(reading ->
                fleet.computeIfAbsent(reading.machineId(), id -> assess(null, reading)));
        return List.copyOf(fleet.values());
    }

    private MachineHealth assess(@Nullable AnomalyPrediction prediction, @Nullable TelemetrySnapshot reading) {
        if (prediction != null) {
            Instant latest = reading != null && reading.ts().isAfter(prediction.windowEnd())
                    ? reading.ts() : prediction.windowEnd();
            if (Duration.between(prediction.windowEnd(), latest).compareTo(maxPredictionAge) <= 0) {
                return modelAssessor.assess(prediction);
            }
        }
        if (reading == null) {
            throw new IllegalStateException("a stale prediction implies a newer reading");
        }
        return ruleAssessor.assess(reading);
    }
}
