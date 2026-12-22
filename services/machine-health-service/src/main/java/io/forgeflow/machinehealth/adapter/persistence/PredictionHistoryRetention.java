package io.forgeflow.machinehealth.adapter.persistence;

import io.forgeflow.machinehealth.MachineHealthProperties;
import io.forgeflow.machinehealth.application.port.PredictionHistory;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Keeps the score history bounded. Idempotent, so every instance may run it. */
@Component
class PredictionHistoryRetention {

    private static final Logger log = LoggerFactory.getLogger(PredictionHistoryRetention.class);

    private final PredictionHistory history;
    private final Clock clock;
    private final Duration retention;

    PredictionHistoryRetention(PredictionHistory history, Clock clock, MachineHealthProperties properties) {
        this.history = history;
        this.clock = clock;
        this.retention = properties.predictionHistoryRetention();
    }

    @Scheduled(initialDelayString = "${machine-health.prediction-history-cleanup-interval:1h}",
            fixedDelayString = "${machine-health.prediction-history-cleanup-interval:1h}")
    public void purge() {
        try {
            int removed = history.purgeRecordedBefore(clock.instant().minus(retention));
            if (removed > 0) {
                log.info("purged {} score history points older than {}", removed, retention);
            }
        } catch (RuntimeException e) {
            log.warn("score history purge will be retried: {}", e.toString());
        }
    }
}
