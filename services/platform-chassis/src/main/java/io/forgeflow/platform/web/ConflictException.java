package io.forgeflow.platform.web;

/** The request is valid but not in the resource's current state, or it lost a concurrent update (HTTP 409). */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
