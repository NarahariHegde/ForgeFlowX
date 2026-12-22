package io.forgeflow.platform.outbox;

/**
 * Transactional outbox. An event is stored in the caller's database transaction, so it
 * exists exactly when the state change it describes was committed; {@link OutboxRelay}
 * delivers it to Kafka afterwards (at least once, in order).
 */
public interface Outbox {

    /** Must be called inside a transaction. The payload is serialized to JSON. */
    void enqueue(String topic, String key, Object payload);
}
