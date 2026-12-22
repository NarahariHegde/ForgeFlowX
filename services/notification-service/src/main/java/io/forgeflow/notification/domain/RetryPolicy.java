package io.forgeflow.notification.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** Exponential backoff: initial, 2x, 4x ... capped at {@code maxBackoff}, for at most {@code maxAttempts}. */
public record RetryPolicy(int maxAttempts, Duration initialBackoff, Duration maxBackoff) {

    public RetryPolicy {
        if (maxAttempts < 1 || initialBackoff.isNegative() || initialBackoff.isZero()
                || maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("invalid retry policy");
        }
    }

    /**
     * @param attempts how many attempts have failed so far, including the one just made
     * @return when to try again, or empty when the delivery should be given up
     */
    public Optional<Instant> nextAttempt(int attempts, Instant now) {
        if (attempts >= maxAttempts) {
            return Optional.empty();
        }
        int doublings = Math.max(0, Math.min(attempts - 1, 30));
        Duration delay = initialBackoff.multipliedBy(1L << doublings);
        if (delay.compareTo(maxBackoff) > 0) {
            delay = maxBackoff;
        }
        return Optional.of(now.plus(delay));
    }
}
