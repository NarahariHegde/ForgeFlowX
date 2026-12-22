package io.forgeflow.notification.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One thing one audience should know about.
 *
 * @param audience  the realm role it is for
 * @param recipient when set, only this user sees it (and the audience only says which role they act in)
 * @param caseId    the recommendation it is about, so the web app can open the case
 * @param dedupKey  identical for every redelivery of the event that caused it
 */
public record Notification(UUID id, NotificationKind kind, Severity severity, String title, String body,
                           @Nullable String machineId, @Nullable UUID caseId, String audience,
                           @Nullable String recipient, String dedupKey, Instant createdAt) {

    public Notification {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(severity);
        if (title.isBlank() || audience.isBlank() || dedupKey.isBlank()) {
            throw new IllegalArgumentException("a notification needs a title, an audience and a dedup key");
        }
    }
}
