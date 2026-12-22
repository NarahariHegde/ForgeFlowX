package io.forgeflow.notification.application.port;

import io.forgeflow.notification.domain.NotificationKind;
import io.forgeflow.notification.domain.Severity;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A notification as one reader sees it, with their own read state. */
public record InboxItem(UUID id, NotificationKind kind, Severity severity, String title, String body,
                        @Nullable String machineId, @Nullable UUID caseId, String audience,
                        @Nullable String recipient, Instant createdAt, boolean read) {
}
