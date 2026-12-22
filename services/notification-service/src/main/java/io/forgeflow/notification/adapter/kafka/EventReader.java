package io.forgeflow.notification.adapter.kafka;

import io.forgeflow.platform.kafka.InvalidEventException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Reads an event tolerantly: fields this service does not use are not part of its contract. */
final class EventReader {

    private EventReader() {
    }

    static <T> T read(JsonMapper json, String payload, Class<T> type, String what) {
        try {
            return json.readValue(payload, type);
        } catch (JacksonException e) {
            throw new InvalidEventException("malformed " + what + " event", e);
        }
    }
}
