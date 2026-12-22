package io.forgeflow.machinehealth.application.port;

import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.machinehealth.domain.ScorePoint;
import java.time.Instant;
import java.util.List;

/**
 * Every accepted prediction, kept for a while so people can see how a machine's score
 * developed. Derived data: {@link PredictionStore} stays the source of the current state.
 */
public interface PredictionHistory {

    /** Keeps the prediction; recording the same window twice changes nothing. */
    void record(AnomalyPrediction prediction);

    /** The newest {@code limit} points of a machine, oldest first. */
    List<ScorePoint> recent(String machineId, int limit);

    /**
     * Removes what was recorded before the cutoff. Wall-clock time, not event time, so a
     * replayed stream from the past is not removed the moment it arrives.
     *
     * @return how many points were removed
     */
    int purgeRecordedBefore(Instant cutoff);
}
