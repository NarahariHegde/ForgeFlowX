package io.forgeflow.assetregistry.domain;

public enum Lifecycle {
    /** Seen in the data stream but not yet confirmed by an asset administrator. */
    DISCOVERED,
    ACTIVE,
    /** Terminal: a retired machine is kept for history and cannot return to service. */
    RETIRED
}
