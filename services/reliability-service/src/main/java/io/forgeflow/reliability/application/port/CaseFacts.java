package io.forgeflow.reliability.application.port;

import io.forgeflow.reliability.domain.CaseFact;
import java.util.Optional;
import java.util.UUID;

public interface CaseFacts {

    /**
     * Serializes writers of one case until the transaction ends. The two event streams are
     * consumed concurrently, so both may update the same case at once.
     */
    void lock(UUID recommendationId);

    Optional<CaseFact> find(UUID recommendationId);

    void save(CaseFact fact);
}
