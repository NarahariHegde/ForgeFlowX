package io.forgeflow.reliability.domain;

/** What a work order event marks in the life of a case, besides its new state. */
public enum Milestone {
    NONE, SCHEDULED, STARTED, COMPLETED, CANCELLED
}
