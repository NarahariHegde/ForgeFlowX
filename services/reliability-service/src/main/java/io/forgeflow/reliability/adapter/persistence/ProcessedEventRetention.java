package io.forgeflow.reliability.adapter.persistence;

import io.forgeflow.reliability.ReliabilityProperties;
import io.forgeflow.reliability.application.port.ProcessedEvents;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps the de-duplication table bounded. Kafka redelivers within minutes, not weeks, so
 * forgetting old ids is safe; the merge is idempotent besides. Every instance may run it.
 */
@Component
class ProcessedEventRetention {

    private static final Logger log = LoggerFactory.getLogger(ProcessedEventRetention.class);

    private final ProcessedEvents processed;
    private final Clock clock;
    private final Duration retention;

    ProcessedEventRetention(ProcessedEvents processed, Clock clock, ReliabilityProperties properties) {
        this.processed = processed;
        this.clock = clock;
        this.retention = properties.processedEventRetention();
    }

    @Scheduled(initialDelayString = "${reliability.processed-event-cleanup-interval:1h}",
            fixedDelayString = "${reliability.processed-event-cleanup-interval:1h}")
    public void purge() {
        try {
            int removed = processed.purgeProcessedBefore(clock.instant().minus(retention));
            if (removed > 0) {
                log.info("forgot {} processed event ids older than {}", removed, retention);
            }
        } catch (RuntimeException e) {
            log.warn("processed event purge will be retried: {}", e.toString());
        }
    }
}
