package io.forgeflow.platform.kafka;

import org.jspecify.annotations.Nullable;

/** The message can never be processed; it is dead-lettered without retries. */
public class InvalidEventException extends RuntimeException {
    public InvalidEventException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
