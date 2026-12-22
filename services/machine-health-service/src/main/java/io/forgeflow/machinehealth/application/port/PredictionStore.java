package io.forgeflow.machinehealth.application.port;

import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import java.util.List;
import java.util.Optional;

/** Latest accepted prediction per machine. */
public interface PredictionStore {

    /**
     * Takes the machine's lock for the rest of the transaction and returns its latest
     * prediction. Concurrent handlers of the same machine wait here, on any instance.
     */
    Optional<AnomalyPrediction> lockLatest(String machineId);

    /** Replaces the machine's latest prediction; requires the lock from {@link #lockLatest}. */
    void save(AnomalyPrediction prediction);

    Optional<AnomalyPrediction> find(String machineId);

    List<AnomalyPrediction> findAll();
}
