package io.forgeflow.reliability.application.port;

import java.time.Instant;
import java.util.UUID;

public interface ProcessedEvents {

    /** @return false when the event was processed before */
    boolean markProcessed(UUID eventId, Instant now);

    int purgeProcessedBefore(Instant cutoff);
}
