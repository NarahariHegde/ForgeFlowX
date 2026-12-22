package io.forgeflow.notification.application.port;

import io.forgeflow.notification.domain.Channel;
import io.forgeflow.notification.domain.DeliveryStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record DeliveryView(UUID notificationId, String title, Channel channel, String target, DeliveryStatus status,
                           int attempts, @Nullable String lastError, Instant updatedAt) {
}
