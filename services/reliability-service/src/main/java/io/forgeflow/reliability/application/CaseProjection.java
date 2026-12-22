package io.forgeflow.reliability.application;

import io.forgeflow.reliability.application.port.CaseFacts;
import io.forgeflow.reliability.application.port.ProcessedEvents;
import io.forgeflow.reliability.domain.CaseFact;
import io.forgeflow.reliability.domain.CaseUpdate;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Folds maintenance events into case facts, exactly once per event id. */
@Service
public class CaseProjection {

    private final CaseFacts facts;
    private final ProcessedEvents processed;
    private final Clock clock;

    public CaseProjection(CaseFacts facts, ProcessedEvents processed, Clock clock) {
        this.facts = facts;
        this.processed = processed;
        this.clock = clock;
    }

    /** @return false when the event had been applied already */
    @Transactional
    public boolean apply(UUID eventId, CaseUpdate update) {
        if (!processed.markProcessed(eventId, clock.instant())) {
            return false;
        }
        facts.lock(update.recommendationId());
        CaseFact fact = facts.find(update.recommendationId())
                .map(existing -> existing.merge(update))
                .orElseGet(() -> CaseFact.from(update));
        facts.save(fact);
        return true;
    }
}
