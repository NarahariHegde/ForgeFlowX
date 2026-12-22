package io.forgeflow.notification.application;

import io.forgeflow.notification.application.port.CaseProjections;
import io.forgeflow.notification.application.port.DeliveryRepository;
import io.forgeflow.notification.application.port.DeliveryView;
import io.forgeflow.notification.application.port.InboxItem;
import io.forgeflow.notification.application.port.NotificationRepository;
import io.forgeflow.notification.application.port.Reader;
import io.forgeflow.notification.domain.Notification;
import io.forgeflow.notification.domain.NotificationRules;
import io.forgeflow.notification.domain.PartFact;
import io.forgeflow.notification.domain.RecommendationFact;
import io.forgeflow.notification.domain.WorkOrderFact;
import io.forgeflow.platform.web.NotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns events into notifications and serves the inbox. A notification and its outbound
 * deliveries are stored in one transaction with the projection change that caused them.
 */
@Service
public class NotificationService {

    private final NotificationRepository notifications;
    private final DeliveryRepository deliveries;
    private final CaseProjections projections;
    private final DeliveryRouting routing;
    private final MeterRegistry metrics;
    private final Clock clock;

    public NotificationService(NotificationRepository notifications, DeliveryRepository deliveries,
                               CaseProjections projections, DeliveryRouting routing, MeterRegistry metrics,
                               Clock clock) {
        this.notifications = notifications;
        this.deliveries = deliveries;
        this.projections = projections;
        this.routing = routing;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Transactional
    public void onRecommendation(RecommendationFact r) {
        Instant now = clock.instant();
        Instant createdAt = Objects.requireNonNullElse(r.createdAt(), now);
        if (RecommendationFact.OPENED.equals(r.eventType())) {
            projections.recommendationOpened(r.id(), r.machineId(), r.facilityId(), createdAt);
        } else if (r.decided()) {
            projections.recommendationDecided(r.id(), r.machineId(), r.facilityId(), createdAt);
        }
        publish(NotificationRules.forRecommendation(r, now));
    }

    @Transactional
    public void onWorkOrder(WorkOrderFact w) {
        projections.workOrderChanged(w);
        publish(NotificationRules.forWorkOrder(w, clock.instant()));
    }

    @Transactional
    public void onMachineDiscovered(String machineId, @Nullable String facilityId) {
        publish(NotificationRules.machineDiscovered(machineId, facilityId, clock.instant()));
    }

    @Transactional
    public void onPart(PartFact part) {
        publish(NotificationRules.forPart(part, clock.instant()));
    }

    /** Stores the notifications not seen before and queues their outbound copies. @return how many were new */
    @Transactional
    public int publish(List<Notification> candidates) {
        int created = 0;
        for (Notification n : candidates) {
            if (!notifications.insertIfAbsent(n)) {
                continue;
            }
            created++;
            metrics.counter("notification.created", "kind", n.kind().name()).increment();
            for (DeliveryRouting.Target target : routing.targetsFor(n)) {
                deliveries.add(n.id(), target.channel(), target.target(), n.createdAt());
            }
        }
        return created;
    }

    @Transactional(readOnly = true)
    public List<InboxItem> inbox(Reader reader, boolean unreadOnly, int limit) {
        return notifications.inbox(reader, unreadOnly, limit);
    }

    @Transactional(readOnly = true)
    public long unreadCount(Reader reader) {
        return notifications.unreadCount(reader);
    }

    @Transactional
    public void markRead(UUID id, Reader reader) {
        if (!notifications.markRead(id, reader, clock.instant())) {
            throw new NotFoundException("notification " + id + " not found");
        }
    }

    @Transactional
    public void markAllRead(Reader reader) {
        notifications.markAllRead(reader, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<DeliveryView> deliveries(int limit) {
        return deliveries.recent(limit);
    }
}
