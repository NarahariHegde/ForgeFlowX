package io.forgeflow.notification.application.port;

import io.forgeflow.notification.domain.Notification;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface NotificationRepository {

    /** @return false when a notification with the same dedup key already exists */
    boolean insertIfAbsent(Notification notification);

    List<InboxItem> inbox(Reader reader, boolean unreadOnly, int limit);

    long unreadCount(Reader reader);

    /** @return false when the notification does not exist or is not visible to the reader */
    boolean markRead(UUID id, Reader reader, Instant now);

    void markAllRead(Reader reader, Instant now);

    int purgeCreatedBefore(Instant cutoff);
}
