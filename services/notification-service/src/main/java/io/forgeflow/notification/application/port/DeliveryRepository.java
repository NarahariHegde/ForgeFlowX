package io.forgeflow.notification.application.port;

import io.forgeflow.notification.domain.Channel;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DeliveryRepository {

    void add(UUID notificationId, Channel channel, String target, Instant now);

    /**
     * Takes up to {@code limit} due deliveries and pushes their next attempt {@code lease} into the
     * future, so no other instance takes them while they are being sent; if this instance dies
     * they become due again when the lease runs out.
     */
    List<DueDelivery> claimDue(Instant now, Duration lease, int limit);

    void sent(long id, int attempts, Instant now);

    void retryAt(long id, int attempts, Instant nextAttempt, String error, Instant now);

    void failed(long id, int attempts, String error, Instant now);

    List<DeliveryView> recent(int limit);
}
